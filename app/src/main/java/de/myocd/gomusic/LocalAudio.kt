package de.myocd.gomusic

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.nio.charset.Charset
import java.security.MessageDigest

/**
 * 设备本地音频文件来源。与还原字符导入 / 已下载的本地歌单区分：
 * 这类歌的歌名、歌手、专辑、封面、歌词全部来自文件本身，不查任何服务端。
 */
const val SRC_DEVICE = "device"

/**
 * 系统「打开方式 / 分享」送进来的本地音频。
 *
 * 只用 MediaMetadataRetriever 读容器里的 Meta 与内嵌封面，
 * 不引第三方解析库、不做联网匹配。同名 .lrc 与内嵌歌词按 UTF-8 / GBK 兜底读取后
 * 落到应用私有目录，避免每次切歌都重新解码文件。
 */
object LocalAudio {
    const val SSID_PREFIX = "dev:"

    private val AUDIO_EXT = setOf(
        "mp3", "flac", "ape", "wav", "m4a", "aac", "ogg", "oga", "opus",
        "wma", "aiff", "aif", "dsf", "dff", "mp4", "m4b", "amr", "mid", "midi",
    )
    private val LRC_TAG = Regex("""\[\d{1,2}:\d{2}(?:[.:]\d{1,3})?\]""")

    fun isDevice(id: String?): Boolean = id?.startsWith(SSID_PREFIX) == true

    /** 同一个 Uri 稳定映射到同一个 ssid，历史与快照才能对得上。
     *  26.12.24：公开给资料库扫描用 —— 以前扫描时若 MediaMetadataRetriever
     *  读不了 file:// 会退回 hashCode 生成另一个 id，播放时按稳定 id 找
     *  devlyric 缓存就永远对不上，内嵌 LRC 自然「无法处理」。 */
    fun stableSsid(uri: Uri): String = ssidOf(uri)

    private fun ssidOf(uri: Uri): String {
        val md = MessageDigest.getInstance("MD5").digest(uri.toString().toByteArray())
        return SSID_PREFIX + md.take(8).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun isAudioName(u: Uri): Boolean {
        val n = u.lastPathSegment ?: return false
        val d = n.lastIndexOf('.')
        return d in 0 until n.lastIndex && n.substring(d + 1).lowercase() in AUDIO_EXT
    }

    /** 从系统 Intent 里取出所有音频 Uri（单曲 / 多曲 / 打开方式） */
    fun urisFrom(intent: Intent): List<Uri> {
        val out = LinkedHashSet<Uri>()
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let { out.add(it) }
            Intent.ACTION_SEND -> intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { out.add(it) }
            Intent.ACTION_SEND_MULTIPLE ->
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { out.addAll(it) }
        }
        val audioMime = intent.type?.startsWith("audio/", ignoreCase = true) == true
        return out.filter { u ->
            audioMime || isAudioName(u) ||
                // ACTION_VIEW 的 content:// 常常不带 MIME 也没有扩展名，交给解码器判断
                (intent.action == Intent.ACTION_VIEW && intent.type == null &&
                    (u.scheme == "content" || u.scheme == "file"))
        }
    }

    /** 尽量长期持有 content:// 的读权限，历史里以后再点也能播 */
    fun takeReadable(ctx: Context, uri: Uri) {
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    private fun displayName(ctx: Context, uri: Uri): String? {
        val q = runCatching {
            ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (c.moveToFirst() && i >= 0) c.getString(i) else null
            }
        }.getOrNull()
        return q ?: runCatching { File(uri.path ?: "").name }.getOrNull()
    }

    private fun sidecarLrc(uri: Uri, file: File? = null): String? {
        val f = file ?: runCatching { uri.path?.let(::File) }.getOrNull() ?: return null
        val lrc = File(f.parentFile, f.nameWithoutExtension + ".lrc")
        if (!lrc.isFile) return null
        val b = lrc.readBytes()
        val body = if (b.size >= 3 && b[0] == 0xEF.toByte() &&
            b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()) b.copyOfRange(3, b.size) else b
        val u = String(body, Charsets.UTF_8)
        return if ('\uFFFD' in u) runCatching { String(body, Charset.forName("GBK")) }.getOrDefault(u) else u
    }

    private fun lyricFile(ctx: Context, id: String): File =
        File(File(ctx.filesDir, "devlyric"), id.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".lrc")

    private fun cacheLyric(ctx: Context, id: String, text: String) {
        runCatching {
            val f = lyricFile(ctx, id)
            f.parentFile?.mkdirs()
            f.writeText(text)
        }
    }

    /** 本地音乐歌词：优先随文件读到的，其次下载目录里的兜底由调用方处理 */
    fun lyricOf(ctx: Context, id: String): String =
        runCatching { lyricFile(ctx, id).takeIf { it.isFile }?.readText().orEmpty() }.getOrDefault("")

    /**
     * 26.12.24：本地音乐内嵌歌词的**唯一**读取入口。
     *
     * 六轨（主 LRC / 逐字 YRC / 罗马音 / 译文）来自容器头尾标签，
     * 同名 .lrc 仍优先；归一化后写进「稳定 ssid」的私有缓存，
     * 播放 / 离线 / 重试都走这里，不会再出现 id 对不上或只读到一轨。
     */
    fun cacheEmbedded(
        ctx: Context, uri: Uri, file: File? = null, cacheId: String? = null,
    ): LyricRaw {
        val id = cacheId ?: ssidOf(uri)
        val tracks = runCatching { TagLyrics.all(ctx, uri, 0L, file) }.getOrDefault(LyricRaw())
        val sidecar = sidecarLrc(uri, file)
        val lrc = runCatching {
            val n = LyricNormalize.normalize(sidecar ?: tracks.lrc)
            // 同名 .lrc 可能只有纯文本，补上递增时间轴才能进滚动歌词
            if (n.isNotBlank() && !LRC_TAG.containsMatchIn(n)) timedPlain(n) else n
        }.getOrDefault("").takeIf { it.isNotBlank() }.orEmpty()
        if (lrc.isNotBlank()) {
            cacheLyric(ctx, id, lrc)
            NmLog.note(
                "本地内嵌歌词：来源=${if (sidecar != null) "同名 .lrc" else "容器标签"}" +
                    " 长度=${lrc.length} 行数=${lrc.lines().size}" +
                    " 时间戳=${LRC_TAG.containsMatchIn(lrc)}" +
                    " 逐字=${tracks.yrc.isNotBlank()} 罗马音=${tracks.romalrc.isNotBlank()}"
            )
        }
        return tracks.copy(lrc = lrc.ifBlank { tracks.lrc })
    }

    /** 26.11.35 / 26.12.24：缓存为空或已损坏时，按 Uri 重解容器标签 */
    fun loadLyric(ctx: Context, id: String, audioUri: String?, file: File? = null): String {
        val cached = lyricOf(ctx, id)
        if (cached.isNotBlank()) {
            // 26.12.10：旧版可能把 YRC / JSON 原文整段缓存成「纯文本歌词」，
            // 归一化后为空说明这份缓存是坏的，删掉重读。
            val n = LyricNormalize.normalize(cached)
            if (n.isNotBlank() && LRC_TAG.containsMatchIn(n)) return n
            clearLyric(ctx, id)
        }
        val u = audioUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
            ?: file?.let { Uri.fromFile(it) } ?: return ""
        return cacheEmbedded(ctx, u, file, id).lrc
    }

    /** 六轨版本：给 tagLyrics() 构造逐字 / 罗马音模型 */
    fun loadTracks(ctx: Context, id: String, audioUri: String?, file: File? = null): LyricRaw {
        val u = audioUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
            ?: file?.let { Uri.fromFile(it) } ?: return LyricRaw()
        return cacheEmbedded(ctx, u, file, id)
    }

    /** 无时间戳纯文本歌词 → 每句 5 秒的 LRC（只给本地兜底用） */
    private fun timedPlain(text: String): String = text.lines()
        .map { it.trim() }.filter { it.isNotEmpty() }
        .mapIndexed { i, line ->
            val sec = i * 5
            "[%02d:%02d.00]%s".format(sec / 60, sec % 60, line)
        }.joinToString("\n")

    fun clearLyric(ctx: Context, id: String) {
        runCatching { lyricFile(ctx, id).takeIf { it.isFile }?.delete() }
    }

    /**
     * 读 Meta 生成 Song。26.12.24：setDataSource(Context, Uri) 在部分 ROM 对
     * file:// / content:// 会抛异常，旧版直接 return null —— 资料库扫描的歌
     * 连容器标签里的内嵌 LRC 都不会被解析。现在三级兜底，且**即使解码器
     * 完全读不了 Meta 也返回文件名兜底的 Song**，歌词解析照常进行。
     */
    fun songOf(
        ctx: Context, uri: Uri, file: File? = null, withLyrics: Boolean = true,
    ): Song? {
        val r = MediaMetadataRetriever()
        var ok = runCatching { r.setDataSource(ctx, uri); true }.getOrDefault(false)
        if (!ok && file != null)
            ok = runCatching { r.setDataSource(file.absolutePath); true }.getOrDefault(false)
        if (!ok && uri.scheme == "file" && !uri.path.isNullOrBlank())
            ok = runCatching { r.setDataSource(uri.path!!); true }.getOrDefault(false)
        val id = ssidOf(uri)
        val disp = displayName(ctx, uri)
        val baseName = disp?.substringBeforeLast('.', disp) ?: "本地音乐"
        var title = baseName.substringAfter(" - ", baseName)
        var artist = baseName.substringBefore(" - ", "").takeIf { it.isNotBlank() } ?: "未知歌手"
        var album = "本地音乐"
        var cover: String? = null
        if (ok) try {
            title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() } ?: title
            artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                ?.takeIf { it.isNotBlank() }
                ?: r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.takeIf { it.isNotBlank() } ?: artist
            album = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                ?.takeIf { it.isNotBlank() } ?: album

            val pic = r.getEmbeddedPicture()
            if (pic != null) {
                val bmp = BitmapFactory.decodeByteArray(pic, 0, pic.size)
                if (bmp != null) {
                    val dir = File(ctx.cacheDir, "devcover")
                    dir.mkdirs()
                    val f = File(dir, id.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".jpg")
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                    cover = Uri.fromFile(f).toString()
                }
            }

        } catch (ignored: Exception) {
        }
        // ok=false 时也必须释放，不能只在 if 块内 finally
        runCatching { r.release() }
        // 26.12.24：歌词与 Meta 解码解耦 —— 解码失败照样读容器头尾标签。
        // withLyrics=false 用于资料库全盘扫描（上千首，不能每首重读标签），
        // 播放时由 loadLyric / loadTracks 按需读一次并缓存。
        if (withLyrics) runCatching { cacheEmbedded(ctx, uri, file, id) }
        return Song(
            ssid = id,
            title = title,
            artist = artist,
            album = album,
            coverUrl = cover,
            source = SRC_DEVICE,
            audioUri = uri.toString(),
        )
    }
}
