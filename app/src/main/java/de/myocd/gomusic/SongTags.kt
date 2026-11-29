package de.myocd.gomusic

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * 26.11.97：把下载的音乐信息写进**歌曲文件自身的元数据**（ID3v2.4 标签），
 * 播放时再从文件里读回来，离线、换设备、用别的播放器打开都还在。
 *
 * 只改写 MP3（网易云 standard / higher / exhigh 的主要格式）：ID3v2 是文件头
 * 的一段字节，前置/替换不碰音频帧，最安全。FLAC / M4A 的标签要改容器结构，
 * 不冒险动原文件，仍由 DownloadMeta 的 sidecar JSON 兜底。
 */
object SongTags {

    /** 从文件读回的歌曲元数据 */
    data class TagInfo(
        val title: String = "",
        val artist: String = "",
        val album: String = "",
        val nmId: Long = 0L,
        val ssid: String = "",
        val quality: String = "",
        val yrc: String = "",
        val lrc: String = "",
        val cover: ByteArray? = null,
    )

    private const val UTF8: Byte = 3

    /** ID3v2.4 的 28 位同步安全整数 */
    private fun synchSafe(n: Int): ByteArray = byteArrayOf(
        ((n shr 21) and 0x7f).toByte(),
        ((n shr 14) and 0x7f).toByte(),
        ((n shr 7) and 0x7f).toByte(),
        (n and 0x7f).toByte(),
    )

    private fun unSynch(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0x7f) shl 21) or
            ((b[off + 1].toInt() and 0x7f) shl 14) or
            ((b[off + 2].toInt() and 0x7f) shl 7) or
            (b[off + 3].toInt() and 0x7f)

    private fun frame(id: String, data: ByteArray): ByteArray =
        id.toByteArray(Charsets.US_ASCII) + synchSafe(data.size) + byteArrayOf(0, 0) + data

    private fun textFrame(id: String, v: String): ByteArray =
        frame(id, byteArrayOf(UTF8) + v.toByteArray(Charsets.UTF_8))

    private fun txxx(desc: String, v: String): ByteArray =
        frame("TXXX", byteArrayOf(UTF8) + desc.toByteArray(Charsets.UTF_8) + 0.toByte() +
            v.toByteArray(Charsets.UTF_8))

    private fun uslt(v: String): ByteArray =
        frame("USLT", byteArrayOf(UTF8) + "eng".toByteArray(Charsets.US_ASCII) + 0.toByte() +
            v.toByteArray(Charsets.UTF_8))

    /** APIC 统一标 image/jpeg：webp 在多数第三方播放器的 ID3 里不被识别 */
    private fun apic(img: ByteArray): ByteArray =
        frame("APIC", byteArrayOf(UTF8) + "image/jpeg".toByteArray(Charsets.US_ASCII) + 0.toByte() +
            byteArrayOf(3, 0) + img) // 3 = front cover

    /** 生成完整 ID3v2.4 标签 */
    fun build(meta: DownloadMeta, cover: ByteArray?): ByteArray {
        val body = ByteArrayOutputStream().apply {
            write(textFrame("TIT2", meta.title))
            write(textFrame("TPE1", meta.artist))
            write(textFrame("TALB", meta.album))
            write(txxx("NM_ID", meta.nmId.toString()))
            write(txxx("SSID", meta.ssid))
            write(txxx("QUALITY", meta.quality))
            write(txxx("YRC", meta.yrc))
            write(uslt(meta.lrc))
            if (cover != null && cover.isNotEmpty()) write(apic(cover))
        }.toByteArray()
        return "ID3".toByteArray(Charsets.US_ASCII) + byteArrayOf(4, 0, 0) +
            synchSafe(body.size) + body
    }

    /** 若文件已有 ID3v2 标签，返回它占用的字节数，供写入时跳过 */
    private fun id3Length(head: ByteArray): Int {
        if (head.size < 10 || head[0] != 'I'.code.toByte() ||
            head[1] != 'D'.code.toByte() || head[2] != '3'.code.toByte()
        ) return 0
        return 10 + unSynch(head, 6)
    }

    /**
     * 把元数据写进音频文件头部。全部流式处理，不把几十 MB 音频读进内存；
     * 只有临时文件完整生成后才覆盖原文件，失败不动原音频（下载照常成功）。
     */
    fun embed(ctx: Context, audioRef: String, meta: DownloadMeta, cover: ByteArray?): Boolean {
        if (audioRef.isBlank()) return false
        val uri = runCatching { Uri.parse(audioRef) }.getOrNull() ?: return false
        if (!audioRef.substringBefore('?').lowercase().endsWith(".mp3")) return false
        val tmp = File(ctx.cacheDir, "id3_${System.nanoTime()}.tmp")
        return try {
            val tag = build(meta, cover)
            val input = openIn(ctx, uri) ?: return false
            input.use { raw ->
                val head = ByteArray(10)
                var n = 0
                while (n < 10) {
                    val r = raw.read(head, n, 10 - n)
                    if (r < 0) break
                    n += r
                }
                val skip = if (n == 10) id3Length(head).toLong() else 0L
                FileOutputStream(tmp).use { out ->
                    out.write(tag)
                    if (skip == 0L) {
                        if (n > 0) out.write(head, 0, n)
                    } else {
                        // head 就是旧标签的前 10 字节，把标签剩余部分跳过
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
                        out.write(buf, 0, r)
                    }
                }
            }
            // 临时文件生成完整后才打开原文件覆盖
            val out = openOutTruncate(ctx, uri) ?: return false
            out.use { o -> tmp.inputStream().use { i -> i.copyTo(o) } }
            true
        } catch (e: Exception) {
            NmLog.note("写入歌曲元数据失败：${e.message}")
            false
        } finally {
            runCatching { tmp.delete() }
        }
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
            else -> ctx.contentResolver.openOutputStream(uri, "w")
        }
    }.getOrNull()

    /** 解析 ID3v2.4 自定义帧；标准字段用 MediaMetadataRetriever 兜底 */
    fun read(ctx: Context, audioRef: String): TagInfo? {
        if (audioRef.isBlank()) return null
        val uri = runCatching { Uri.parse(audioRef) }.getOrNull() ?: return null
        val parsed = runCatching { parseId3(ctx, uri) }.getOrNull()
        if (parsed != null && (parsed.title.isNotBlank() || parsed.nmId > 0L)) return parsed
        // 非 MP3 / 没有自定义标签：用系统解析器读容器自带的标准字段与封面
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(ctx, uri)
            val t = TagInfo(
                title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty(),
                artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty(),
                album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty(),
                cover = mmr.embeddedPicture,
            )
            t.takeIf { it.title.isNotBlank() || it.artist.isNotBlank() || it.cover != null }
                ?: parsed
        } catch (e: Exception) {
            parsed
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun parseId3(ctx: Context, uri: Uri): TagInfo? {
        val input = openIn(ctx, uri) ?: return null
        val body: ByteArray
        try {
            val head = ByteArray(10)
            var n = 0
            while (n < 10) {
                val r = input.read(head, n, 10 - n)
                if (r < 0) break
                n += r
            }
            if (n != 10) return null
            val size = id3Length(head)
            if (size <= 10 || size > 32 * 1024 * 1024) return null
            val b = ByteArray(size - 10)
            var off = 0
            while (off < b.size) {
                val r = input.read(b, off, b.size - off)
                if (r < 0) break
                off += r
            }
            body = b
        } finally {
            runCatching { input.close() }
        }
        var title = ""; var artist = ""; var album = ""
        var nmId = 0L; var ssid = ""; var quality = ""; var yrc = ""; var lrc = ""
        var cover: ByteArray? = null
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
                "USLT" -> {
                    val z = indexOfZero(d, 4)
                    if (z >= 0) lrc = text(z + 1)
                }
                "TXXX" -> {
                    val z = indexOfZero(d, 1)
                    if (z < 0) continue
                    val k = String(d, 1, z - 1, Charsets.UTF_8)
                    val v = text(z + 1)
                    when (k) {
                        "NM_ID" -> nmId = v.toLongOrNull() ?: 0L
                        "SSID" -> ssid = v
                        "QUALITY" -> quality = v
                        "YRC" -> yrc = v
                    }
                }
                "APIC" -> {
                    val z1 = indexOfZero(d, 1)
                    if (z1 < 0) continue
                    val z2 = indexOfZero(d, z1 + 2)
                    if (z2 >= 0 && z2 + 1 < d.size) cover = d.copyOfRange(z2 + 1, d.size)
                }
            }
        }
        return TagInfo(title, artist, album, nmId, ssid, quality, yrc, lrc, cover)
    }

    private fun indexOfZero(b: ByteArray, from: Int): Int {
        for (i in from until b.size) if (b[i] == 0.toByte()) return i
        return -1
    }
}
