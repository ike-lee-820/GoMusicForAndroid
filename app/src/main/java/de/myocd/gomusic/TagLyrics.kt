package de.myocd.gomusic

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.Charset

/**
 * 26.11.35：直接读取音频容器标签里的内嵌歌词。
 *
 * Android 的 MediaMetadataRetriever 只暴露 TITLE / ARTIST / ALBUM / DURATION 等
 * 固定 key，并没有 LYRIC / USLT / UNSYNCEDLYRICS 这一项；26.11.34 从
 * WRITER / AUTHOR / GENRE / COMPOSER 里找时间戳，实际几乎永远落空。
 * 这里只读文件头尾字节自行解标签，不引第三方库、不联网、不整文件解码。
 */
/**
 * 26.12.24：多带两个字段 —— [track] 标明这是主歌词 / 逐字 / 罗马音 / 译文，
 * [rawText] 保留归一化之前的容器原文（YRC 逐字时间轴不能被 toLrc 抹掉）。
 */
data class TagLyric(
    val source: String,
    val text: String,
    val timed: Boolean,
    val rank: Int,
    val track: Int = TagLyrics.TRACK_LRC,
    val rawText: String = text,
)

object TagLyrics {
    const val TRACK_NONE = -1
    const val TRACK_LRC = 0
    const val TRACK_YRC = 1
    const val TRACK_ROMAN = 2
    const val TRACK_TRANS = 3

    // 26.12.24：ID3v2 里动辄几 MB 的前置封面会把 USLT / SYLT 挤到 1.5MB 之外，
    // 旧窗口直接把内嵌 LRC 截断；APEv2 在文件尾同理。放宽到 8MB / 2MB。
    private const val HEAD_LIMIT = 8 * 1024 * 1024
    private const val TAIL_LIMIT = 2 * 1024 * 1024
    private val LRC = Regex("""\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?\]""")

    /** 26.12.24：容器里的歌词 key 千奇百怪，统一归一化后判断是哪一轨。
     *  覆盖：LYRICS / UNSYNCEDLYRICS / SYNCEDLYRICS / LRC / USLT / SYLT /
     *  ©lyr / WM/Lyrics(WMA) / LYRICS:ENG / LYRICS-JPN / GOMUSIC_LRC /
     *  ----:com.apple.iTunes:LYRICS / YRC / YROMALRC / ROMALRC / YTLRC / TLYRIC。
     */
    fun lyricTrack(rawKey: String): Int {
try {
        var k = rawKey.trim().uppercase()
        if (k.startsWith("----:")) k = k.substringAfterLast(':').trim()
        k = k.removePrefix("WM/").removePrefix("WM ").removePrefix("©")
            .replace(Regex("""[_.\-]+"""), " ")
            .replace(Regex("""\s+"""), " ").trim()
        val base = k.substringBefore(':').trim()
        return when {
            base.contains("YROMALRC") || base.contains("YROMA") ||
                base == "ROMALRC" || base == "ROMA LRC" ||
                base.contains("ROMAJI") || base == "ROMAN" -> TRACK_ROMAN
            base.contains("YTLRC") || base == "TLYRIC" ||
                base.contains("TRANSLAT") || base == "TRANS" -> TRACK_TRANS
            base == "YRC" || base.contains("YRC") -> TRACK_YRC
            base.contains("LYRIC") || base.contains("LRC") || base == "LYR" ||
                base == "USLT" || base == "ULT" || base == "SYLT" ||
                base == "SLT" -> TRACK_LRC
            else -> TRACK_NONE
        }
} catch (e: Throwable) { Robustness.log("TagLyrics.lyricTrack", e); throw e }
    }

    private val LYRIC_KEYS = setOf(
        "UNSYNCEDLYRICS", "UNSYNCED LYRICS", "LYRICS", "LRC",
        "SYNCEDLYRICS", "SYNCED LYRICS", "USLT", "©LYR",
        "GOMUSIC_LRC", "YRC", "YROMALRC", "ROMALRC", "YTLRC", "TLYRIC",
        "WM/LYRICS", "WM/LYRICS_SYNCHRONISED",
    )

    /** 候选按优先级排序；无时间戳的纯文本补上时间轴，交给现有 parseLrc 滚动 */
    fun candidates(
        ctx: Context, uri: Uri, durationMs: Long, file: File? = null,
    ): List<TagLyric> {
        val parts = readParts(ctx, uri, file) ?: return emptyList()
        val out = ArrayList<TagLyric>()
        out += id3v2At(parts.head, 0)
        val chunk = indexOf(parts.head, "ID3 ".toByteArray(), 0, 256 * 1024)
        if (chunk >= 0) out += id3v2At(parts.head, chunk + 8)
        out += flac(parts.head)
        out += ogg(parts.head)
        out += mp4(parts.head)
        out += mp4(parts.tail)
        out += ape(parts.tail)
        out += asf(parts.head, parts.tail)
        // 26.12.10：所有候选先归一化 —— yrc / JSON 解析成 LRC，制作信息行
        // 与识别不出的结构化数据直接丢弃；绝不给一段 JSON 补时间轴。
        return out.mapNotNull { c ->
            // 26.12.41：标签窗口里的二进制碎片解出乱码不能直接当歌词
            val n = LyricNormalize.normalize(LocalLyricText.sanitize(c.text))
            if (n.isBlank()) return@mapNotNull null
            val timed = c.timed || LRC.containsMatchIn(n)
            val rank = when {
                c.track != TRACK_LRC -> 9 + c.track   // 多语言轨排在主歌词之后
                c.source.endsWith("/GOMUSIC_LRC") -> 0
                c.source.contains("SYNC") -> 1
                c.source.endsWith("/YRC") -> 5
                else -> c.rank
            }
            c.copy(
                text = if (timed) n else toLrc(n, durationMs),
                timed = true,
                rank = rank,
            )
        }.sortedBy { it.rank }
    }

    fun best(
        ctx: Context, uri: Uri, durationMs: Long = 0L, file: File? = null,
    ): TagLyric? = candidates(ctx, uri, durationMs, file).firstOrNull()

    /** 26.12.24：一个容器里的六轨全部收齐，给本地音乐构造逐字 / 罗马音模型 */
    fun all(
        ctx: Context, uri: Uri, durationMs: Long = 0L, file: File? = null,
    ): LyricRaw {
        var lrc = ""
        var yrc = ""
        var romalrc = ""
        var tlyric = ""
        for (c in candidates(ctx, uri, durationMs, file)) {
            when (c.track) {
                TRACK_LRC -> if (lrc.isBlank()) lrc = c.text
                TRACK_YRC -> if (yrc.isBlank()) yrc = c.rawText
                // 用 candidates 已归一化 / 补过时间轴的文本；直接用 rawText
                // 可能是无时间戳纯文本，attach() 会一条都贴不上。
                TRACK_ROMAN -> if (romalrc.isBlank()) romalrc = c.text
                TRACK_TRANS -> if (tlyric.isBlank()) tlyric = c.text
            }
        }
        // 只有逐字 / 多语言轨、没有行级 LRC 时，用归一化后的逐字原文补一份
        if (lrc.isBlank() && yrc.isNotBlank())
            lrc = LyricNormalize.normalize(yrc)
        return LyricRaw(
            yrc = yrc, lrc = lrc, romalrc = romalrc, tlyric = tlyric,
        )
    }

    /** 26.12.24：统一入口 —— 给「没有下载记录」的资料库本地歌曲用 */
    fun read(
        ctx: Context, audioRef: String?, file: File? = null, durationMs: Long = 0L,
    ): LyricRaw {
        if (audioRef.isNullOrBlank() && file == null) return LyricRaw()
        val uri = audioRef?.let { runCatching { Uri.parse(it) }.getOrNull() }
            ?: file?.let { Uri.fromFile(it) } ?: return LyricRaw()
        return all(ctx, uri, durationMs, file)
    }

    // ------------------------------------------------------------ 读取头尾
    private class Parts(val head: ByteArray, val tail: ByteArray)

    private fun readParts(ctx: Context, uri: Uri, file: File? = null): Parts? {
try {
        val f = file?.takeIf { it.isFile }
            ?: runCatching {
                uri.path?.let(::File)?.takeIf { it.isFile && (uri.scheme == null || uri.scheme == "file") }
            }.getOrNull()
        if (f != null) return readFile(f)
        // content:// 优先 AssetFileDescriptor（可随机读头尾）；部分 provider 不实现，
        // 退回 openInputStream 顺序读，最多 10MB，照样能拆出头尾。
        return try {
            val afd = runCatching { ctx.contentResolver.openAssetFileDescriptor(uri, "r") }.getOrNull()
            if (afd != null) {
                val ch = FileInputStream(afd.fileDescriptor).channel
                val base = afd.startOffset
                val total = if (afd.length >= 0) afd.length else maxOf(0L, ch.size() - base)
                val head = readAt(ch, base, minOf(total, HEAD_LIMIT.toLong()).toInt())
                val tn = if (total > HEAD_LIMIT.toLong())
                    minOf(total - HEAD_LIMIT.toLong(), TAIL_LIMIT.toLong()).toInt() else 0
                val tail = if (tn > 0) readAt(ch, base + total - tn.toLong(), tn) else ByteArray(0)
                afd.close()
                Parts(head, tail)
            } else {
                val all = ctx.contentResolver.openInputStream(uri)?.use { i ->
                    val buf = java.io.ByteArrayOutputStream()
                    val tmp = ByteArray(64 * 1024)
                    var left = 10 * 1024 * 1024
                    while (left > 0) {
                        val n = i.read(tmp, 0, minOf(tmp.size, left))
                        if (n < 0) break
                        buf.write(tmp, 0, n); left -= n
                    }
                    buf.toByteArray()
                } ?: return null
                val hn = minOf(all.size, HEAD_LIMIT)
                val to = minOf(all.size, HEAD_LIMIT + TAIL_LIMIT)
                Parts(all.copyOfRange(0, hn), all.copyOfRange(hn, to))
            }
        } catch (e: Exception) {
            null
        }
} catch (e: Throwable) { Robustness.log("TagLyrics.readParts", e); throw e }
    }

    private fun readFile(f: File): Parts? = try {
        FileInputStream(f).channel.use { ch ->
            val total = f.length()
            val head = readAt(ch, 0L, minOf(total, HEAD_LIMIT.toLong()).toInt())
            val tn = if (total > HEAD_LIMIT.toLong())
                minOf(total - HEAD_LIMIT.toLong(), TAIL_LIMIT.toLong()).toInt() else 0
            val tail = if (tn > 0) readAt(ch, total - tn.toLong(), tn) else ByteArray(0)
            Parts(head, tail)
        }
    } catch (e: Exception) { null }

    private fun readAt(ch: FileChannel, off: Long, n: Int): ByteArray {
try {
        if (n <= 0) return ByteArray(0)
        val b = ByteArray(n)
        ch.position(off)
        var done = 0
        while (done < n) {
            val r = ch.read(ByteBuffer.wrap(b, done, n - done))
            if (r <= 0) break
            done += r
        }
        return if (done == n) b else b.copyOf(done)
} catch (e: Throwable) { Robustness.log("TagLyrics.readAt", e); throw e }
    }

    // ------------------------------------------------------------ ID3v2
    private fun id3v2At(buf: ByteArray, start: Int): List<TagLyric> {
        if (start + 10 > buf.size) return emptyList()
        if (b(buf, start) != 'I'.code || b(buf, start + 1) != 'D'.code || b(buf, start + 2) != '3'.code)
            return emptyList()
        val ver = b(buf, start + 3)
        if (ver !in 2..4) return emptyList()
        val flags = b(buf, start + 5)
        val size = if (ver == 4) syncsafe(buf, start + 6) else be32(buf, start + 6)
        if (size <= 0L || size > 64L * 1024 * 1024) return emptyList()
        val tagEnd = minOf(buf.size.toLong(), start + 10L + size).toInt()
        var pos = start + 10
        if (flags and 0x40 != 0) {
            val ext = if (ver == 4) syncsafe(buf, pos) else be32(buf, pos) + 4
            pos += maxOf(4, ext.toInt())
        }
        val out = ArrayList<TagLyric>()
        var guard = 0
        while (pos + 6 <= tagEnd && guard++ < 20000) {
            val idLen = if (ver == 2) 3 else 4
            val hdr = if (ver == 2) 6 else 10
            if (pos + hdr > tagEnd) break
            val id = ascii(buf, pos, idLen)
            if (id.isBlank() || id.all { it.code == 0 }) break
            val fsz = when (ver) {
                2 -> be24(buf, pos + 3).toInt()
                4 -> syncsafe(buf, pos + 4).toInt()
                else -> be32(buf, pos + 4).toInt()
            }
            val dp = pos + hdr
            val de = minOf(tagEnd, dp + fsz)
            if (fsz <= 0 || de <= dp || de > buf.size) break
            var frame = buf.copyOfRange(dp, de)
            if (flags and 0x80 != 0) frame = deUnsync(frame)
            when (id) {
                "USLT", "ULT" -> parseUslt(frame)?.let {
                    out += TagLyric("ID3v2 $id", it, LRC.containsMatchIn(it), 2,
                        TRACK_LRC, it)
                }
                "SYLT", "SLT" -> parseSylt(frame)?.let {
                    out += TagLyric("ID3v2 $id", it, true, 0, TRACK_LRC, it)
                }
                "TXXX" -> parseTxxx(frame)?.let {
                    val tr = when {
                        it.second.contains("YRC") -> TRACK_YRC
                        it.second.contains("ROMA") -> TRACK_ROMAN
                        it.second.contains("TRANS") || it.second.contains("TLYRIC") -> TRACK_TRANS
                        else -> TRACK_LRC
                    }
                    out += TagLyric("ID3v2 TXXX/${it.second}", it.first,
                        LRC.containsMatchIn(it.first), 4, tr, it.first)
                }
            }
            pos = de
        }
        return out
    }

    private fun parseUslt(f: ByteArray): String? {
try {
        if (f.size < 5) return null
        val enc = b(f, 0)
        val st = skipDesc(f, 4, enc)
        if (st >= f.size) return null
        return decode(f.copyOfRange(st, f.size), enc).trim().takeIf { it.isNotBlank() }
} catch (e: Throwable) { Robustness.log("TagLyrics.parseUslt", e); throw e }
    }

    private fun parseTxxx(f: ByteArray): Pair<String, String>? {
try {
        if (f.size < 3) return null
        val enc = b(f, 0)
        val st = skipDesc(f, 1, enc)
        if (st >= f.size) return null
        val de = st - if (enc == 1 || enc == 2) 2 else 1
        if (de < 1) return null
        val desc = decode(f.copyOfRange(1, de), enc).uppercase()
        if (lyricTrack(desc) == TRACK_NONE && !desc.contains("LYRIC") &&
            !desc.contains("YRC") && !desc.contains("ROMA")) return null
        val v = decode(f.copyOfRange(st, f.size), enc).trim()
        return v.takeIf { it.isNotBlank() }?.let { it to desc }
} catch (e: Throwable) { Robustness.log("TagLyrics.parseTxxx", e); throw e }
    }

    /** SYLT：enc+lang+format+type+desc，逐条 (文本 NUL + 4 字节时间) */
    private fun parseSylt(f: ByteArray): String? {
try {
        if (f.size < 7) return null
        val enc = b(f, 0)
        val fmt = b(f, 4)
        var i = skipDesc(f, 6, enc)
        val wide = enc == 1 || enc == 2
        val term = if (wide) 2 else 1
        val sb = StringBuilder()
        var guard = 0
        while (i < f.size && guard++ < 20000) {
            var e = i
            if (wide) {
                while (e + 1 < f.size && !(b(f, e) == 0 && b(f, e + 1) == 0)) e += 2
            } else {
                while (e < f.size && b(f, e) != 0) e++
            }
            if (e <= i) break
            val text = decode(f.copyOfRange(i, e), enc).trim()
            val tp = e + term
            if (tp + 4 > f.size) break
            val raw = be32(f, tp)
            // format=2 是毫秒；format=1 是 MPEG 帧，按 44.1kHz 约 26ms/帧换算
            val ms = if (fmt == 2) raw else raw * 26L
            if (text.isNotEmpty()) sb.append('[').append(fmtTime(ms)).append(']').append(text).append('\n')
            i = tp + 4
        }
        return sb.toString().trim().takeIf { it.isNotBlank() }
} catch (e: Throwable) { Robustness.log("TagLyrics.parseSylt", e); throw e }
    }

    private fun skipDesc(f: ByteArray, from: Int, enc: Int): Int {
        var i = from
        if (enc == 1 || enc == 2) {
            while (i + 1 < f.size) {
                if (b(f, i) == 0 && b(f, i + 1) == 0) return i + 2
                i += 2
            }
        } else {
            while (i < f.size) {
                if (b(f, i) == 0) return i + 1
                i++
            }
        }
        return f.size
    }

    private fun decode(x: ByteArray, enc: Int): String = try {
        when (enc) {
            1 -> when {
                x.size >= 2 && b(x, 0) == 0xFF && b(x, 1) == 0xFE ->
                    String(x, 2, x.size - 2, Charsets.UTF_16LE)
                x.size >= 2 && b(x, 0) == 0xFE && b(x, 1) == 0xFF ->
                    String(x, 2, x.size - 2, Charsets.UTF_16BE)
                else -> String(x, Charsets.UTF_16LE)
            }
            2 -> String(x, Charsets.UTF_16BE)
            3 -> String(x, Charsets.UTF_8)
            // 26.12.41：ID3 enc=0 常是 GBK / GB18030，统一按乱码评分挑编码
            else -> LocalLyricText.decode(x)
        }
    } catch (e: Exception) {
        String(x, Charsets.UTF_8)
    }

    private fun deUnsync(x: ByteArray): ByteArray {
        val out = ArrayList<Byte>(x.size)
        var i = 0
        while (i < x.size) {
            out.add(x[i])
            if (b(x, i) == 0xFF && i + 1 < x.size && b(x, i + 1) == 0) i++
            i++
        }
        return out.toByteArray()
    }

    // ------------------------------------------------------------ FLAC / Ogg Vorbis Comment
    private fun flac(h: ByteArray): List<TagLyric> {
try {
        if (h.size < 4 || ascii(h, 0, 4) != "fLaC") return emptyList()
        var p = 4
        val out = ArrayList<TagLyric>()
        var guard = 0
        while (p + 4 <= h.size && guard++ < 1000) {
            val last = (b(h, p) and 0x80) != 0
            val type = b(h, p) and 0x7f
            val len = be24(h, p + 1).toInt()
            val d = p + 4
            if (d + len > h.size) break
            if (type == 4) out += vorbis(h, d, minOf(h.size, d + len), "FLAC")
            p = d + len
            if (last) break
        }
        return out
} catch (e: Throwable) { Robustness.log("TagLyrics.flac", e); throw e }
    }

    private fun ogg(h: ByteArray): List<TagLyric> {
try {
        val lim = minOf(h.size, 2 * 1024 * 1024)
        // 26.12.24：以前找的是 \x01vorbis（identification header），把采样率
        // 等字节当成 vendor length，OGG 内嵌 LRC 永远解析不出来。
        // 真正的 Vorbis Comment 头是 \x03vorbis；Opus 是 OpusTags。
        val comment = byteArrayOf(
            3, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(),
            'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte(),
        )
        var marker = indexOf(h, "OpusTags".toByteArray(), 0, lim)
        var mlen = 8
        if (marker < 0) {
            marker = indexOf(h, comment, 0, lim)
            mlen = 7
        }
        if (marker < 0) {
            // 兼容少数工具仍把歌词塞在 identification 之后的写法
            val ident = byteArrayOf(
                1, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(),
                'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte(),
            )
            marker = indexOf(h, comment, indexOf(h, ident, 0, lim).coerceAtLeast(0), lim)
            mlen = 7
        }
        if (marker < 0) return emptyList()
        return vorbis(h, marker + mlen, h.size, "Ogg")
} catch (e: Throwable) { Robustness.log("TagLyrics.ogg", e); throw e }
    }

    /** WMA / ASF：Extended Content Description 里的 WM/Lyrics（UTF-16LE） */
    private fun asf(head: ByteArray, tail: ByteArray): List<TagLyric> {
try {
        val out = ArrayList<TagLyric>()
        for (buf in listOf(head, tail)) {
            val names = listOf("WM/Lyrics", "WM/Lyrics_Synchronised")
            for (name in names) {
                val nb = name.toByteArray(Charsets.UTF_16LE)
                var from = 0
                var guard = 0
                while (guard++ < 8) {
                    val i = indexOf(buf, nb, from, buf.size)
                    if (i < 0) break
                    from = i + nb.size
                    val p = i + nb.size + 2   // 跳过 name 的 NUL 终止符
                    if (p + 4 > buf.size) continue
                    val type = le16(buf, p)
                    val len = le16(buf, p + 2)
                    if (type != 0 && type != 1) continue
                    val st = p + 4
                    if (len <= 0 || st + len > buf.size) continue
                    val t = runCatching {
                        String(buf, st, len, Charsets.UTF_16LE).trimEnd('\u0000')
                    }.getOrNull()?.trim().orEmpty()
                    if (t.isNotEmpty()) out += TagLyric(
                        "ASF $name", t, LRC.containsMatchIn(t), 3, TRACK_LRC, t,
                    )
                }
            }
        }
        return out
} catch (e: Throwable) { Robustness.log("TagLyrics.asf", e); throw e }
    }

    private fun le16(x: ByteArray, o: Int): Int = b(x, o) or (b(x, o + 1) shl 8)

    private fun vorbis(buf: ByteArray, st: Int, end: Int, src: String): List<TagLyric> {
try {
        var p = st
        if (p + 4 > end) return emptyList()
        val vl = le32(buf, p)
        if (vl < 0L || p + 4L + vl > end.toLong()) return emptyList()
        p = (p + 4L + vl).toInt()
        if (p + 4 > end) return emptyList()
        val cnt = le32(buf, p)
        if (cnt < 0L || cnt > 10000L) return emptyList()
        p += 4
        return vorbisEntries(buf, p, end, cnt, src)
} catch (e: Throwable) { Robustness.log("TagLyrics.vorbis", e); throw e }
    }

    private fun vorbisEntries(buf: ByteArray, from: Int, end: Int, cnt: Long, src: String): List<TagLyric> {
        var p = from
        val out = ArrayList<TagLyric>()
        var guard = 0
        while (p + 4 <= end && out.size.toLong() < cnt && guard++ < 20000) {
            val l = le32(buf, p)
            if (l < 0L || p + 4L + l > end.toLong()) break
            p += 4
            val kv = String(buf, p, l.toInt(), Charsets.UTF_8)
            p += l.toInt()
            val eq = kv.indexOf('=')
            if (eq > 0) {
                val k = kv.substring(0, eq).uppercase()
                val v = kv.substring(eq + 1).trim()
                val track = lyricTrack(k)
                if ((k in LYRIC_KEYS || track != TRACK_NONE) && v.isNotEmpty()) {
                    val tr = if (track == TRACK_NONE) TRACK_LRC else track
                    val rank = when {
                        k == "GOMUSIC_LRC" -> 0
                        k.contains("SYNC") -> 1
                        k == "YRC" -> 5
                        else -> 3
                    }
                    out += TagLyric("$src/$k", v, LRC.containsMatchIn(v), rank, tr, v)
                }
            }
        }
        return out
    }

    // ------------------------------------------------------------ MP4 / M4A ©lyr
    private fun mp4(buf: ByteArray): List<TagLyric> {
try {
        val pat = byteArrayOf(0xA9.toByte(), 'l'.code.toByte(), 'y'.code.toByte(), 'r'.code.toByte())
        val out = ArrayList<TagLyric>()
        var from = 0
        var guard = 0
        while (guard++ < 20) {
            val i = indexOf(buf, pat, from, buf.size)
            if (i < 0) break
            from = i + 4
            val d = indexOf(buf, "data".toByteArray(), i, minOf(buf.size, i + 512))
            if (d < 4) continue
            val sz = be32(buf, d - 4)
            val ps = d + 4 + 8
            val pe = minOf(buf.size.toLong(), d - 4L + sz).toInt()
            if (sz < 16L || pe <= ps || ps > buf.size) continue
            val t = runCatching { String(buf, ps, pe - ps, Charsets.UTF_8) }.getOrNull()?.trim().orEmpty()
            if (t.isNotEmpty()) out += TagLyric(
                "MP4 ©lyr", t, LRC.containsMatchIn(t), 3, TRACK_LRC, t,
            )
        }
        return out
} catch (e: Throwable) { Robustness.log("TagLyrics.mp4", e); throw e }
    }

    // ------------------------------------------------------------ APEv2（文件尾）
    private fun ape(tail: ByteArray): List<TagLyric> {
try {
        val out = ArrayList<TagLyric>()
        for (i in tail.size - 32 downTo 0) {
            if (ascii(tail, i, 8) != "APETAGEX") continue
            val size = le32(tail, i + 12)
            val count = le32(tail, i + 16)
            val fl = le32(tail, i + 20)
            if (size < 32L || size > tail.size.toLong()) break
            var p = tail.size - size.toInt()
            if ((fl and 0x80000000L) != 0L) p += 32
            val end = tail.size - 32
            var guard = 0
            while (p + 8 <= end && out.size.toLong() < count && guard++ < 20000) {
                val vs = le32(tail, p)
                p += 8
                var ke = p
                while (ke < end && b(tail, ke) != 0) ke++
                val key = ascii(tail, p, ke - p).uppercase()
                p = ke + 1
                if (vs < 0L || p.toLong() + vs > end.toLong()) break
                val track = lyricTrack(key)
                if (key in LYRIC_KEYS || track != TRACK_NONE) {
                    val v = runCatching { String(tail, p, vs.toInt(), Charsets.UTF_8) }.getOrNull()?.trim().orEmpty()
                    if (v.isNotEmpty()) {
                        val tr = if (track == TRACK_NONE) TRACK_LRC else track
                        out += TagLyric("APEv2 $key", v, LRC.containsMatchIn(v), 3, tr, v)
                    }
                }
                p += vs.toInt()
            }
            break
        }
        return out
} catch (e: Throwable) { Robustness.log("TagLyrics.ape", e); throw e }
    }

    // ------------------------------------------------------------ 纯文本补时间轴
    private fun toLrc(text: String, durationMs: Long): String {
try {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return ""
        val d = if (durationMs > 0) durationMs else lines.size * 3500L
        val start = minOf(4000L, d / 12L)
        val step = maxOf(1200L, (d - start) / lines.size.toLong())
        val sb = StringBuilder()
        lines.forEachIndexed { i, l ->
            sb.append('[').append(fmtTime(start + i.toLong() * step)).append(']').append(l).append('\n')
        }
        return sb.toString()
} catch (e: Throwable) { Robustness.log("TagLyrics.toLrc", e); throw e }
    }

    private fun fmtTime(ms: Long): String {
        val m = ms / 60000L
        val s = (ms % 60000L) / 1000L
        val c = ms % 1000L
        return "%02d:%02d.%03d".format(m, s, c)
    }

    // ------------------------------------------------------------ 字节工具
    private fun b(x: ByteArray, i: Int): Int = if (i in x.indices) x[i].toInt() and 0xff else 0
    private fun be32(x: ByteArray, o: Int): Long =
        (b(x, o).toLong() shl 24) or (b(x, o + 1).toLong() shl 16) or
            (b(x, o + 2).toLong() shl 8) or b(x, o + 3).toLong()
    private fun be24(x: ByteArray, o: Int): Long =
        (b(x, o).toLong() shl 16) or (b(x, o + 1).toLong() shl 8) or b(x, o + 2).toLong()
    private fun le32(x: ByteArray, o: Int): Long =
        b(x, o).toLong() or (b(x, o + 1).toLong() shl 8) or
            (b(x, o + 2).toLong() shl 16) or (b(x, o + 3).toLong() shl 24)
    private fun syncsafe(x: ByteArray, o: Int): Long =
        ((b(x, o).toLong() and 0x7fL) shl 21) or ((b(x, o + 1).toLong() and 0x7fL) shl 14) or
            ((b(x, o + 2).toLong() and 0x7fL) shl 7) or (b(x, o + 3).toLong() and 0x7fL)
    private fun ascii(x: ByteArray, o: Int, n: Int): String {
        val a = ByteArray(n)
        for (i in 0 until n) a[i] = (b(x, o + i) and 0x7f).toByte()
        return String(a, Charsets.ISO_8859_1)
    }
    private fun indexOf(h: ByteArray, n: ByteArray, from: Int, limit: Int): Int {
        val end = minOf(limit, h.size)
        var i = maxOf(0, from)
        while (i + n.size <= end) {
            var ok = true
            for (j in n.indices) {
                if (h[i + j] != n[j]) { ok = false; break }
            }
            if (ok) return i
            i++
        }
        return -1
    }
}
