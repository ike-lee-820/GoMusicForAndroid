package de.myocd.gomusic

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Base64
import kotlinx.serialization.encodeToString
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * 26.11.98：把下载的音乐信息**合并进单个 FLAC 文件本身**。
 *
 * 用 FLAC 原生 METADATA_BLOCK：
 * - 保留 STREAMINFO（必须第一块）
 * - VORBIS_COMMENT：TITLE / ARTIST / ALBUM / UNSYNCEDLYRICS（标准歌词字段）
 *   / LYRICS / YRC / NM_ID / SSID / QUALITY / GOMUSIC_META（完整 JSON）
 * - PICTURE：type=3 前置封面，mime 用 image/jpeg 或 image/png（不用 webp，兼容第三方播放器）
 *
 * 这样交付到 Download/GoMusic/音乐/ 的只有**一个 .flac**，foobar2000 / VLC /
 * Poweramp / 多数音乐播放器都能直接读到歌名、歌手、专辑、歌词和内嵌封面。
 * 音频帧原样拷贝，只重建文件头的 metadata 区，不重编码。
 *
 * MP3 仍写 ID3v2.4（兼容 26.11.97），M4A / OGG 不动容器，由 App 索引兜底。
 */
object SongTags {

    enum class Format(val ext: String, val mime: String) {
        FLAC("flac", "audio/flac"),
        MP3("mp3", "audio/mpeg"),
        M4A("m4a", "audio/mp4"),
        OGG("ogg", "audio/ogg"),
        UNKNOWN("mp3", "audio/mpeg"),
    }

    /** 从容器读回的全部信息 */
    data class TagInfo(
        val title: String = "",
        val artist: String = "",
        val album: String = "",
        val nmId: Long = 0L,
        val ssid: String = "",
        val quality: String = "",
        val yrc: String = "",
        val lrc: String = "",
        /** 26.12.12：多语言轨（YTLRC / YROMALRC / TLYRIC / ROMALRC） */
        val ytlrc: String = "",
        val yromalrc: String = "",
        val tlyric: String = "",
        val romalrc: String = "",
        /** 完整 DownloadMeta JSON（GOMUSIC_META） */
        val metaJson: String = "",
        /** 译文 JSON 数组字符串（GOMUSIC_TRANS） */
        val transJson: String = "",
        val cover: ByteArray? = null,
        val coverMime: String = "",
        val container: String = "",
    )

    private const val VENDOR = "GoMusic/26.11.98"
    private const val MAX_META_BYTES = 16 * 1024 * 1024

    // ---------- 字节工具 ----------
    private fun be32(v: Int): ByteArray = byteArrayOf(
        (v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte(),
    )
    private fun le32(v: Int): ByteArray = byteArrayOf(
        v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte(),
    )
    private fun be24(v: Int): ByteArray = byteArrayOf(
        (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte(),
    )
    private fun rbe32(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xff) shl 24) or ((b[o + 1].toInt() and 0xff) shl 16) or
            ((b[o + 2].toInt() and 0xff) shl 8) or (b[o + 3].toInt() and 0xff)
    private fun rle32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8) or
            ((b[o + 2].toInt() and 0xff) shl 16) or ((b[o + 3].toInt() and 0xff) shl 24)
    private fun rbe24(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xff) shl 16) or ((b[o + 1].toInt() and 0xff) shl 8) or
            (b[o + 2].toInt() and 0xff)

    private fun readFully(i: InputStream, n: Int): ByteArray? {
try {
        val b = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = i.read(b, off, n - off)
            if (r < 0) return null
            off += r
        }
        return b
} catch (e: Throwable) { Robustness.log("SongTags.readFully", e); throw e }
    }

    private fun skipFully(i: InputStream, n: Long) {
try {
        var left = n
        val buf = ByteArray(64 * 1024)
        while (left > 0) {
            val r = i.skip(left)
            if (r > 0) { left -= r; continue }
            val k = i.read(buf, 0, minOf(buf.size, left.toInt()))
            if (k < 0) break
            left -= k
        }
} catch (e: Throwable) { Robustness.log("SongTags.skipFully", e); throw e }
    }

    // ---------- 格式与图片 ----------
    fun detect(f: File): Format {
try {
        val h = runCatching { FileInputStream(f).use { readFully(it, 12) } }.getOrNull()
            ?: return Format.UNKNOWN
        if (h.size >= 4 && String(h, 0, 4, Charsets.US_ASCII) == "fLaC") return Format.FLAC
        if (h.size >= 4 && String(h, 0, 4, Charsets.US_ASCII) == "OggS") return Format.OGG
        if (h.size >= 8 && String(h, 4, 4, Charsets.US_ASCII) == "ftyp") return Format.M4A
        if (h.size >= 3 && String(h, 0, 3, Charsets.US_ASCII) == "ID3") return Format.MP3
        if (h.size >= 2 && (h[0].toInt() and 0xff) == 0xFF &&
            (h[1].toInt() and 0xE0) == 0xE0
        ) return Format.MP3
        return Format.UNKNOWN
} catch (e: Throwable) { Robustness.log("SongTags.detect", e); throw e }
    }

    /** 按魔数给 PICTURE 一个所有播放器都认的 mime */
    fun imageMime(b: ByteArray?): String = when {
        b == null -> ""
        b.size > 4 && (b[0].toInt() and 0xff) == 0x89 && b[1] == 'P'.code.toByte() -> "image/png"
        b.size > 3 && (b[0].toInt() and 0xff) == 0xFF && (b[1].toInt() and 0xff) == 0xD8 -> "image/jpeg"
        b.size > 12 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(b, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/jpeg" // 兜底，尽量不传 webp
        else -> "image/jpeg"
    }

    private fun imageSize(b: ByteArray): Pair<Int, Int> = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        (o.outWidth.coerceAtLeast(0)) to (o.outHeight.coerceAtLeast(0))
    }.getOrDefault(0 to 0)

    /** App 私有目录的封面缩略图：只给界面显示用，不是交付文件，可随时从 FLAC 重建 */
    fun ensureCover(ctx: Context, ssid: String, cover: ByteArray?, mime: String): String? {
try {
        if (cover == null || cover.isEmpty()) return null
        val dir = File(ctx.filesDir, "covers").apply { mkdirs() }
        val ext = if (mime == "image/png") "png" else "jpg"
        val f = File(dir, "${ssid.hashCode().toString().replace("-", "m")}.$ext")
        if (!f.isFile || f.length() != cover.size.toLong()) {
            runCatching { f.writeBytes(cover) }
        }
        return Uri.fromFile(f).toString()
} catch (e: Throwable) { Robustness.log("SongTags.ensureCover", e); throw e }
    }

    // ---------- Vorbis Comment ----------
    /** 去掉 LRC 时间轴，给「只看纯文本歌词」的播放器用 */
    private fun plainLyrics(lrc: String): String = lrc.lines().joinToString("\n") {
        it.replace(Regex("""\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?\]"""), "").trim()
    }.trim()

    /**
     * 26.11.98：全部元信息写进 VORBIS_COMMENT。
     * 标准字段（TITLE/ARTIST/ALBUM/DATE/GENRE/TRACKNUMBER/LYRICS/
     * SYNCEDLYRICS/UNSYNCEDLYRICS）保证 foobar2000 / VLC / Poweramp / Kodi
     * 等第三方播放器直接读到歌名、歌手、专辑、歌词；封面除独立 PICTURE 块外
     * 再以 METADATA_BLOCK_PICTURE 写一份，兼容只读 comment 的播放器。
     */
    private fun comments(meta: DownloadMeta, cover: ByteArray?, mime: String): List<String> {
try {
        val out = ArrayList<String>()
        fun put(k: String, v: String) { if (v.isNotBlank()) out += "$k=$v" }
        put("TITLE", meta.title)
        put("ARTIST", meta.artist)
        put("ALBUMARTIST", meta.artist)
        put("ALBUM", meta.album)
        put("DATE", java.text.SimpleDateFormat("yyyy", java.util.Locale.US)
            .format(java.util.Date(meta.time)))
        put("GENRE", "Pop")
        if (meta.nmId > 0L) put("TRACKNUMBER", "1")
        // 三种歌词写法都给：纯文本最通用，带时间轴给支持同步歌词的播放器
        if (meta.lrc.isNotBlank()) {
            put("LYRICS", plainLyrics(meta.lrc))
            put("UNSYNCEDLYRICS", plainLyrics(meta.lrc))
            put("SYNCEDLYRICS", meta.lrc)
            put("GOMUSIC_LRC", meta.lrc)
        }
        put("YRC", meta.yrc)
        // 26.12.12：罗马音 / 译文轨也写进同一个文件，换设备拷走仍有逐字+罗马音
        put("YTLRC", meta.ytlrc)
        put("YROMALRC", meta.yromalrc)
        put("TLYRIC", meta.tlyric)
        put("ROMALRC", meta.romalrc)
        put("NM_ID", meta.nmId.toString())
        put("SSID", meta.ssid)
        put("QUALITY", meta.quality)
        // 完整元信息自包含：App 换设备后仍能从这一个文件读回全部字段
        put("GOMUSIC_META", Http.json.encodeToString(meta.copy(cover = "")))
        put("GOMUSIC_TRANS", meta.trans)
        if (cover != null && cover.isNotEmpty()) {
            put("METADATA_BLOCK_PICTURE",
                Base64.encodeToString(
                    block(6, picturePayload(cover, mime), false), Base64.NO_WRAP))
        }
        return out
} catch (e: Throwable) { Robustness.log("SongTags.comments", e); throw e }
    }

    private fun vorbisBlock(meta: DownloadMeta, cover: ByteArray?, mime: String): ByteArray {
try {
        val cs = comments(meta, cover, mime)
        val bo = ByteArrayOutputStream().apply {
            val vendor = VENDOR.toByteArray(Charsets.UTF_8)
            write(le32(vendor.size))
            write(vendor)
            write(le32(cs.size))
            cs.forEach {
                val b = it.toByteArray(Charsets.UTF_8)
                write(le32(b.size))
                write(b)
            }
        }.toByteArray()
        return block(4, bo, false)
} catch (e: Throwable) { Robustness.log("SongTags.vorbisBlock", e); throw e }
    }

    /** 标准 FLAC PICTURE 块的 payload（不含 4 字节块头） */
    private fun picturePayload(cover: ByteArray, mime: String): ByteArray {
try {
        val m = mime.ifBlank { "image/jpeg" }.toByteArray(Charsets.US_ASCII)
        val (w, h) = imageSize(cover)
        val bo = ByteArrayOutputStream().apply {
            write(be32(3))                 // 3 = Front Cover
            write(be32(m.size)); write(m)
            write(be32(0))                 // 描述为空
            write(be32(w)); write(be32(h))
            write(be32(24)); write(be32(0))
            write(be32(cover.size)); write(cover)
        }
        return bo.toByteArray()
} catch (e: Throwable) { Robustness.log("SongTags.picturePayload", e); throw e }
    }

    private fun pictureBlock(cover: ByteArray?, mime: String): ByteArray? {
try {
        if (cover == null || cover.isEmpty()) return null
        return block(6, picturePayload(cover, mime), false)
} catch (e: Throwable) { Robustness.log("SongTags.pictureBlock", e); throw e }
    }

    private fun block(type: Int, payload: ByteArray, last: Boolean): ByteArray {
        val head = byteArrayOf(((if (last) 0x80 else 0) or (type and 0x7f)).toByte()) +
            be24(payload.size)
        return head + payload
    }

    // ---------- FLAC 写入 ----------
    private fun writeFlac(src: File, dst: File, meta: DownloadMeta, cover: ByteArray?, mime: String): Boolean =
        runCatching {
            FileInputStream(src).use { i ->
                val magic = readFully(i, 4) ?: return@runCatching false
                if (String(magic, 0, 4, Charsets.US_ASCII) != "fLaC") return@runCatching false
                var streamInfo: ByteArray? = null
                var last = false
                var audioOffset = 4L
                while (!last) {
                    val h = readFully(i, 4) ?: return@runCatching false
                    last = (h[0].toInt() and 0x80) != 0
                    val type = h[0].toInt() and 0x7f
                    val len = rbe24(h, 1)
                    if (len < 0 || len > MAX_META_BYTES) return@runCatching false
                    val payload = readFully(i, len) ?: return@runCatching false
                    if (type == 0 && streamInfo == null) streamInfo = payload
                    audioOffset += 4L + len
                }
                val si = streamInfo ?: return@runCatching false
                val blocks = ArrayList<ByteArray>()
                blocks += block(0, si, false)
                blocks += vorbisBlock(meta, cover, mime)
                pictureBlock(cover, mime)?.let { blocks += it }
                // 末尾留 4KB PADDING，方便后续更新译文时重写标签
                blocks += block(1, ByteArray(4096), true)
                FileOutputStream(dst).use { o ->
                    o.write("fLaC".toByteArray(Charsets.US_ASCII))
                    blocks.forEach { o.write(it) }
                    // 音频帧从原 metadata 结束位置原样拷贝，不重编码
                    FileInputStream(src).use { raw ->
                        skipFully(raw, audioOffset)
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val r = raw.read(buf)
                            if (r < 0) break
                            o.write(buf, 0, r)
                        }
                    }
                }
                true
            }
        }.getOrDefault(false)

    // ---------- MP3 / ID3v2.4（兼容 26.11.97） ----------
    private const val UTF8: Byte = 3
    private fun synchSafe(n: Int): ByteArray = byteArrayOf(
        ((n shr 21) and 0x7f).toByte(), ((n shr 14) and 0x7f).toByte(),
        ((n shr 7) and 0x7f).toByte(), (n and 0x7f).toByte(),
    )
    private fun unSynch(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0x7f) shl 21) or ((b[o + 1].toInt() and 0x7f) shl 14) or
            ((b[o + 2].toInt() and 0x7f) shl 7) or (b[o + 3].toInt() and 0x7f)
    private fun frame(id: String, d: ByteArray): ByteArray =
        id.toByteArray(Charsets.US_ASCII) + synchSafe(d.size) + byteArrayOf(0, 0) + d
    private fun textFrame(id: String, v: String): ByteArray =
        frame(id, byteArrayOf(UTF8) + v.toByteArray(Charsets.UTF_8))
    private fun txxx(k: String, v: String): ByteArray =
        frame("TXXX", byteArrayOf(UTF8) + k.toByteArray(Charsets.UTF_8) + 0.toByte() +
            v.toByteArray(Charsets.UTF_8))
    private fun uslt(v: String): ByteArray =
        frame("USLT", byteArrayOf(UTF8) + "eng".toByteArray(Charsets.US_ASCII) + 0.toByte() +
            v.toByteArray(Charsets.UTF_8))
    private fun apic(img: ByteArray): ByteArray =
        frame("APIC", byteArrayOf(UTF8) + "image/jpeg".toByteArray(Charsets.US_ASCII) + 0.toByte() +
            byteArrayOf(3, 0) + img)

    private fun id3Tag(meta: DownloadMeta, cover: ByteArray?): ByteArray {
try {
        val body = ByteArrayOutputStream().apply {
            write(textFrame("TIT2", meta.title))
            write(textFrame("TPE1", meta.artist))
            write(textFrame("TALB", meta.album))
            write(txxx("NM_ID", meta.nmId.toString()))
            write(txxx("SSID", meta.ssid))
            write(txxx("QUALITY", meta.quality))
            write(txxx("YRC", meta.yrc))
            write(txxx("YTLRC", meta.ytlrc))
            write(txxx("YROMALRC", meta.yromalrc))
            write(txxx("TLYRIC", meta.tlyric))
            write(txxx("ROMALRC", meta.romalrc))
            write(txxx("GOMUSIC_META", Http.json.encodeToString(meta.copy(cover = ""))))
            write(txxx("GOMUSIC_TRANS", meta.trans))
            write(uslt(meta.lrc))
            if (cover != null && cover.isNotEmpty()) write(apic(cover))
        }.toByteArray()
        return "ID3".toByteArray(Charsets.US_ASCII) + byteArrayOf(4, 0, 0) +
            synchSafe(body.size) + body
} catch (e: Throwable) { Robustness.log("SongTags.id3Tag", e); throw e }
    }

    private fun id3Length(h: ByteArray): Int {
        if (h.size < 10 || String(h, 0, 3, Charsets.US_ASCII) != "ID3") return 0
        return 10 + unSynch(h, 6)
    }

    private fun writeMp3(src: File, dst: File, meta: DownloadMeta, cover: ByteArray?): Boolean =
        runCatching {
            FileInputStream(src).use { raw ->
                val head = readFully(raw, 10) ?: return@runCatching false
                val skip = id3Length(head).toLong()
                FileOutputStream(dst).use { o ->
                    o.write(id3Tag(meta, cover))
                    if (skip == 0L) o.write(head)
                    else {
                        var left = skip - 10
                        val buf = ByteArray(64 * 1024)
                        while (left > 0) {
                            val r = raw.read(buf, 0, minOf(buf.size, left.toInt()))
                            if (r < 0) break
                            left -= r
                        }
                    }
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val r = raw.read(buf)
                        if (r < 0) break
                        o.write(buf, 0, r)
                    }
                }
                true
            }
        }.getOrDefault(false)

    /** 原地给本地文件打标签；返回 false 表示格式不支持或失败（原文件不动） */
    fun tagFile(file: File, meta: DownloadMeta, cover: ByteArray?, mime: String = ""): Boolean {
try {
        val fmt = detect(file)
        if (fmt != Format.FLAC && fmt != Format.MP3) return false
        val tmp = File(file.parentFile, file.name + ".tagged")
        return try {
            val m = meta.copy(container = fmt.ext, coverMime = if (cover != null) mime else "")
            val ok = when (fmt) {
                Format.FLAC -> writeFlac(file, tmp, m, cover, mime)
                Format.MP3 -> writeMp3(file, tmp, m, cover)
                else -> false
            }
            if (!ok) return false
            if (!tmp.renameTo(file)) {
                FileOutputStream(file, false).use { o -> tmp.inputStream().use { i -> i.copyTo(o) } }
            }
            true
        } catch (e: Exception) {
            NmLog.note("写入歌曲元数据失败：${e.message}")
            false
        } finally {
            runCatching { tmp.delete() }
        }
} catch (e: Throwable) { Robustness.log("SongTags.tagFile", e); throw e }
    }

    /**
     * 26.11.98：下载完成后补译文，直接改写同一个音频文件里的 Vorbis Comment，
     * 不再额外生成 .trans.json。保留原有 PICTURE 封面。
     */
    fun updateInline(ctx: Context, audioRef: String, meta: DownloadMeta): Boolean {
try {
        if (audioRef.isBlank()) return false
        val uri = runCatching { Uri.parse(audioRef) }.getOrNull() ?: return false
        val tmp = File(ctx.cacheDir, "tag_${System.nanoTime()}.tmp")
        return try {
            val input = openIn(ctx, uri) ?: return false
            input.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
            val cur = read(ctx, audioRef)
            val cover = cur?.cover
            val mime = cur?.coverMime.orEmpty()
            if (!tagFile(tmp, meta, cover, mime)) return false
            val out = openOutTruncate(ctx, uri) ?: return false
            out.use { o -> tmp.inputStream().use { i -> i.copyTo(o) } }
            LocalLib.invalidateTags(audioRef)
            true
        } catch (e: Exception) {
            NmLog.note("更新内嵌元信息失败：${e.message}")
            false
        } finally {
            runCatching { tmp.delete() }
        }
} catch (e: Throwable) { Robustness.log("SongTags.updateInline", e); throw e }
    }

    private fun openIn(ctx: Context, uri: Uri): InputStream? = runCatching {
        when (uri.scheme) {
            "file" -> uri.path?.let { File(it).takeIf { f -> f.isFile }?.inputStream() }
            else -> ctx.contentResolver.openInputStream(uri)
        }
    }.getOrNull()

    private fun openOutTruncate(ctx: Context, uri: Uri): OutputStream? = runCatching {
        when (uri.scheme) {
            "file" -> uri.path?.let { FileOutputStream(File(it), false) }
            else -> ctx.contentResolver.openOutputStream(uri, "wt")
                ?: ctx.contentResolver.openOutputStream(uri, "w")
        }
    }.getOrNull()

    // ---------- 读取 ----------
    fun read(ctx: Context, audioRef: String): TagInfo? {
try {
        if (audioRef.isBlank()) return null
        val uri = runCatching { Uri.parse(audioRef) }.getOrNull() ?: return null
        val head = openIn(ctx, uri)?.use { readFully(it, 4) }
        when {
            head != null && String(head, 0, 4, Charsets.US_ASCII) == "fLaC" ->
                return runCatching { parseFlac(ctx, uri) }.getOrNull()
            head != null && String(head, 0, 3, Charsets.US_ASCII) == "ID3" ->
                return runCatching { parseId3(ctx, uri) }.getOrNull()
        }
        // 其它容器：系统解析器读标准字段（App 索引仍兜底完整 meta）
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(ctx, uri)
            TagInfo(
                title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty(),
                artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty(),
                album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty(),
                cover = mmr.embeddedPicture,
                coverMime = imageMime(mmr.embeddedPicture),
            )
        } catch (e: Exception) {
            null
        } finally {
            runCatching { mmr.release() }
        }
} catch (e: Throwable) { Robustness.log("SongTags.read", e); throw e }
    }

    private fun parseFlac(ctx: Context, uri: Uri): TagInfo? = runCatching {
        val input = openIn(ctx, uri) ?: return@runCatching null
        input.use { i ->
            val magic = readFully(i, 4) ?: return@runCatching null
            if (String(magic, 0, 4, Charsets.US_ASCII) != "fLaC") return@runCatching null
            val kv = HashMap<String, String>()
            var cover: ByteArray? = null
            var coverMime = ""
            var last = false
            var guard = 0L
            while (!last && guard < MAX_META_BYTES) {
                val h = readFully(i, 4) ?: break
                last = (h[0].toInt() and 0x80) != 0
                val type = h[0].toInt() and 0x7f
                val len = rbe24(h, 1)
                if (len < 0 || len > MAX_META_BYTES) break
                val p = readFully(i, len) ?: break
                guard += 4L + len
                when (type) {
                    4 -> parseVorbis(p, kv)
                    6 -> {
                        val pic = parsePicture(p)
                        if (pic != null) { cover = pic.first; coverMime = pic.second }
                    }
                }
            }
            if (cover == null) {
                val b64 = kv["METADATA_BLOCK_PICTURE"]
                if (!b64.isNullOrBlank()) {
                    val raw = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
                    if (raw != null && raw.size > 4 && (raw[0].toInt() and 0x7f) == 6) {
                        val pic = parsePicture(raw.copyOfRange(4, raw.size))
                        if (pic != null) { cover = pic.first; coverMime = pic.second }
                    }
                }
            }
            val inline = runCatching {
                Http.json.decodeFromString<DownloadMeta>(kv["GOMUSIC_META"].orEmpty())
            }.getOrNull()
            fun v(k: String) = kv[k].orEmpty()
            TagInfo(
                title = v("TITLE").ifBlank { inline?.title.orEmpty() },
                artist = v("ARTIST").ifBlank { inline?.artist.orEmpty() },
                album = v("ALBUM").ifBlank { inline?.album.orEmpty() },
                nmId = v("NM_ID").toLongOrNull() ?: inline?.nmId ?: 0L,
                ssid = v("SSID").ifBlank { inline?.ssid.orEmpty() },
                quality = v("QUALITY").ifBlank { inline?.quality.orEmpty() },
                yrc = v("YRC").ifBlank { inline?.yrc.orEmpty() },
                ytlrc = v("YTLRC").ifBlank { inline?.ytlrc.orEmpty() },
                yromalrc = v("YROMALRC").ifBlank { inline?.yromalrc.orEmpty() },
                tlyric = v("TLYRIC").ifBlank { inline?.tlyric.orEmpty() },
                romalrc = v("ROMALRC").ifBlank { inline?.romalrc.orEmpty() },
                // LYRICS / UNSYNCEDLYRICS 存的是纯文本，时间轴在 GOMUSIC_LRC /
                // SYNCEDLYRICS 里；优先读这两项，否则行级歌词会丢时间戳。
                lrc = v("GOMUSIC_LRC").ifBlank { v("SYNCEDLYRICS") }
                    .ifBlank { v("LYRICS") }.ifBlank { inline?.lrc.orEmpty() },
                metaJson = v("GOMUSIC_META"),
                transJson = v("GOMUSIC_TRANS").ifBlank { inline?.trans.orEmpty() },
                cover = cover,
                coverMime = coverMime.ifBlank { imageMime(cover) },
                container = "flac",
            )
        }
    }.getOrNull()

    private fun parseVorbis(p: ByteArray, kv: MutableMap<String, String>) {
try {
        if (p.size < 8) return
        var o = 0
        val vendorLen = rle32(p, o); o += 4
        if (vendorLen < 0 || o + vendorLen > p.size) return
        o += vendorLen
        if (o + 4 > p.size) return
        val count = rle32(p, o); o += 4
        if (count < 0 || count > 100000) return
        repeat(count) {
            if (o + 4 > p.size) return
            val n = rle32(p, o); o += 4
            if (n < 0 || o + n > p.size) return
            val s = String(p, o, n, Charsets.UTF_8)
            o += n
            val eq = s.indexOf('=')
            if (eq > 0) kv[s.substring(0, eq).uppercase()] = s.substring(eq + 1)
        }
} catch (e: Throwable) { Robustness.log("SongTags.parseVorbis", e); throw e }
    }

    private fun parsePicture(p: ByteArray): Pair<ByteArray, String>? {
try {
        if (p.size < 32) return null
        var o = 4 // picture type
        val mimeLen = rbe32(p, o); o += 4
        if (mimeLen < 0 || o + mimeLen > p.size) return null
        val mime = String(p, o, mimeLen, Charsets.US_ASCII); o += mimeLen
        if (o + 4 > p.size) return null
        val descLen = rbe32(p, o); o += 4
        if (descLen < 0 || o + descLen + 20 > p.size) return null
        o += descLen + 16 // width/height/depth/colors
        if (o + 4 > p.size) return null
        val dataLen = rbe32(p, o); o += 4
        if (dataLen < 0 || o + dataLen > p.size) return null
        return p.copyOfRange(o, o + dataLen) to mime
} catch (e: Throwable) { Robustness.log("SongTags.parsePicture", e); throw e }
    }

    private fun parseId3(ctx: Context, uri: Uri): TagInfo? = runCatching {
        val input = openIn(ctx, uri) ?: return@runCatching null
        input.use { i ->
            val head = readFully(i, 10) ?: return@runCatching null
            val size = id3Length(head)
            if (size <= 10 || size > MAX_META_BYTES) return@runCatching null
            val body = readFully(i, size - 10) ?: return@runCatching null
            var title = ""; var artist = ""; var album = ""
            var nmId = 0L; var ssid = ""; var quality = ""; var yrc = ""; var lrc = ""
            var ytlrc = ""; var yromalrc = ""; var tlyric = ""; var romalrc = ""
            var metaJson = ""; var transJson = ""; var cover: ByteArray? = null
            var p = 0
            while (p + 10 <= body.size) {
                val id = String(body, p, 4, Charsets.US_ASCII)
                val len = unSynch(body, p + 4)
                if (len < 0 || p + 10 + len > body.size) break
                val d = body.copyOfRange(p + 10, p + 10 + len)
                p += 10 + len
                if (d.isEmpty()) continue
                fun text(from: Int): String = if (from >= d.size) "" else
                    String(d, from, d.size - from, Charsets.UTF_8).trimEnd('\u0000')
                when (id) {
                    "TIT2" -> title = text(1)
                    "TPE1" -> artist = text(1)
                    "TALB" -> album = text(1)
                    "USLT" -> { val z = zero(d, 4); if (z >= 0) lrc = text(z + 1) }
                    "TXXX" -> {
                        val z = zero(d, 1); if (z < 0) continue
                        val k = String(d, 1, z - 1, Charsets.UTF_8)
                        val v = text(z + 1)
                        when (k) {
                            "NM_ID" -> nmId = v.toLongOrNull() ?: 0L
                            "SSID" -> ssid = v
                            "QUALITY" -> quality = v
                            "YRC" -> yrc = v
                            "YTLRC" -> ytlrc = v
                            "YROMALRC" -> yromalrc = v
                            "TLYRIC" -> tlyric = v
                            "ROMALRC" -> romalrc = v
                            "GOMUSIC_META" -> metaJson = v
                            "GOMUSIC_TRANS" -> transJson = v
                        }
                    }
                    "APIC" -> {
                        val z1 = zero(d, 1); if (z1 < 0) continue
                        val z2 = zero(d, z1 + 2)
                        if (z2 >= 0 && z2 + 1 < d.size) cover = d.copyOfRange(z2 + 1, d.size)
                    }
                }
            }
            val inline = runCatching {
                Http.json.decodeFromString<DownloadMeta>(metaJson)
            }.getOrNull()
            TagInfo(
                title = title.ifBlank { inline?.title.orEmpty() },
                artist = artist.ifBlank { inline?.artist.orEmpty() },
                album = album.ifBlank { inline?.album.orEmpty() },
                nmId = if (nmId > 0L) nmId else inline?.nmId ?: 0L,
                ssid = ssid.ifBlank { inline?.ssid.orEmpty() },
                quality = quality.ifBlank { inline?.quality.orEmpty() },
                yrc = yrc.ifBlank { inline?.yrc.orEmpty() },
                ytlrc = ytlrc.ifBlank { inline?.ytlrc.orEmpty() },
                yromalrc = yromalrc.ifBlank { inline?.yromalrc.orEmpty() },
                tlyric = tlyric.ifBlank { inline?.tlyric.orEmpty() },
                romalrc = romalrc.ifBlank { inline?.romalrc.orEmpty() },
                lrc = lrc.ifBlank { inline?.lrc.orEmpty() },
                metaJson = metaJson,
                transJson = transJson.ifBlank { inline?.trans.orEmpty() },
                cover = cover,
                coverMime = imageMime(cover),
                container = "mp3",
            )
        }
    }.getOrNull()

    private fun zero(b: ByteArray, from: Int): Int {
        for (i in from until b.size) if (b[i] == 0.toByte()) return i
        return -1
    }
}
