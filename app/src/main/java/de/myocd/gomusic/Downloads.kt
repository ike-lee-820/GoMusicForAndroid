package de.myocd.gomusic

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** 一条下载记录：音频 + 封面 + 歌词 + 信息文件的位置 */
@Serializable
data class DownloadRecord(
    val ssid: String,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val quality: String = "",
    /** 音频：content:// 或 file:// */
    val audio: String = "",
    val cover: String = "",
    val lyric: String = "",
    /** 26.11.96：yrc 原文文件（yrc 优先；没有 yrc 时为空） */
    val yrc: String = "",
    /** 26.11.96：在线查到的网易云 id，播放本地音乐时据此查信息 */
    val nmId: Long = 0L,
    /** 译文：Download/GoMusic/翻译 下的 JSON 文件（按逻辑行对齐） */
    val trans: String = "",
    /** 26.11.96：meta 元信息 JSON（yrc/lrc/封面/专辑/歌手/网易云 id） */
    val meta: String = "",
    val time: Long = 0L,
)

/**
 * 26.11.96：下载完成后写入的 meta 元信息。
 *
 * yrc 优先（有逐字原文就存原文），lrc 始终保留一份供行级歌词链路读取；
 * 专辑图片转 webp 后存 [cover]，[coverWebp] 标明转换是否成功；
 * 专辑名 / 歌手名 / 网易云 id 都来自在线查找（[Netease.onlineSong] /
 * [Netease.resolveSongId]），播放本地音乐时按 ssid 读这份 meta 即可查信息。
 */
@Serializable
data class DownloadMeta(
    val ssid: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val nmId: Long = 0L,
    val quality: String = "",
    val audioUrl: String = "",
    val cover: String = "",
    val coverWebp: Boolean = false,
    val yrc: String = "",
    val lrc: String = "",
    val yrcRef: String = "",
    val lrcRef: String = "",
    /** 26.11.97：是否已把以上信息写进音频文件自身的 ID3 标签 */
    val tagsWritten: Boolean = false,
    val time: Long = 0L,
)

object LocalLib {
    /** 公共下载目录下的子目录名 */
    const val ROOT = "GoMusic"
    const val AUDIO_DIR = "音乐"
    const val COVER_DIR = "封面"
    const val LYRIC_DIR = "歌词"
    /** 歌词译文随下载一起保存，离线播放时从这里调取 */
    const val TRANS_DIR = "翻译"
    const val META_DIR = "歌曲信息"
    /** MV 视频单独放一个目录：和音频不是一个东西，混在「音乐」里不好找 */
    const val MV_DIR = "MV"

    fun dirText(): String = "Download/$ROOT/"

    private fun safe(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "_").trim().take(80).ifBlank { "unknown" }

    /** 打开公共 Download/GoMusic/... 下的输出目标，返回 (MediaStore Uri, 旧版本 File) */
    private fun openOut(ctx: Context, sub: String, name: String, mime: String): Pair<Uri?, File?> {
        return if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$ROOT/$sub")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val u = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
            u to null
        } else {
            val d = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "$ROOT/$sub",
            )
            if (!d.exists()) d.mkdirs()
            null to File(d, name)
        }
    }

    private fun stream(ctx: Context, u: Uri?, f: File?): OutputStream? =
        runCatching { u?.let { ctx.contentResolver.openOutputStream(it) } ?: f?.outputStream() }.getOrNull()

    private fun finish(ctx: Context, u: Uri?) {
        if (u == null || Build.VERSION.SDK_INT < 29) return
        runCatching {
            val v = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            ctx.contentResolver.update(u, v, null, null)
        }
    }

    private fun uriText(u: Uri?, f: File?): String =
        u?.toString() ?: f?.let { Uri.fromFile(it).toString() } ?: ""

    private fun write(ctx: Context, sub: String, name: String, mime: String, data: ByteArray): String {
        val (u, f) = openOut(ctx, sub, name, mime)
        val s = stream(ctx, u, f) ?: return ""
        runCatching { s.use { it.write(data) } }
        finish(ctx, u)
        return uriText(u, f)
    }

    /**
     * 下载 MV 视频到 Download/GoMusic/MV 下，返回文件位置（content:// 或 file://）。
     *
     * MV 地址是直链（多数是 mp4），直接按流写入即可，不用像歌曲那样
     * 另外补封面 / 歌词 / 信息文件。
     */
    fun downloadMv(
        ctx: Context,
        title: String,
        url: String,
        onProgress: ((readBytes: Long, totalBytes: Long) -> Unit)? = null,
    ): String {
        val ext = url.substringBefore('?').substringAfterLast('.', "mp4")
            .takeIf { it.length in 2..4 } ?: "mp4"
        val mime = if (ext == "mp4") "video/mp4" else "video/*"
        val (u, f) = openOut(ctx, MV_DIR, "${safe(title)}.$ext", mime)
        val os = stream(ctx, u, f) ?: throw java.io.IOException("无法写入下载目录")
        os.use { Http.fetch(url, it, onProgress) }
        finish(ctx, u)
        return uriText(u, f)
    }

    /** 简介页长按大图：把图片存到 Download/GoMusic/图片，返回文件位置 */
    fun saveImage(ctx: Context, name: String, url: String): String {
        val raw = url.substringBefore('?').substringAfterLast('.', "jpg").lowercase()
        val ext = raw.takeIf { it.length in 2..4 && it.all { c -> c.isLetterOrDigit() } } ?: "jpg"
        val mime = when (ext) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            else -> "image/jpeg"
        }
        val (u, f) = openOut(ctx, "图片", "${safe(name)}.$ext", mime)
        val os = stream(ctx, u, f) ?: throw java.io.IOException("无法写入下载目录")
        os.use { Http.fetch(url, it) }
        finish(ctx, u)
        return uriText(u, f)
    }

    /**
     * 26.11.80：简介页大图下载，与界面上这张图有没有加载出来完全解耦。
     *
     * 旧版只把 st.cover 原样交给 Http.fetch（无 UA / Referer、http 明文、
     * URL 为空或带低清 param 时都直接失败），而且失败原因被吞掉，只提示
     * 「图片下载失败」。这里把每个地址展开成 https 化 / 高清档 / 原图 /
     * 原始地址多组候选，带浏览器请求头逐个尝试，校验响应确实是图片后才落盘。
     */
    fun saveImageSmart(ctx: Context, name: String, urls: List<String>): String {
        val candidates = urls.asSequence()
            .map { it.trim() }
            .filter { it.startsWith("http", ignoreCase = true) }
            .flatMap { raw ->
                val secure = if (raw.startsWith("http://")) {
                    "https://" + raw.removePrefix("http://")
                } else raw
                sequenceOf(
                    hdCoverUrl(secure, 2000),   // 高清档
                    secure.substringBefore('?'), // 不带参数原图
                    secure,                      // https 原样
                    raw,                         // 原始地址（含参数）
                )
            }
            .filterNotNull()
            .distinct()
            .toList()
        if (candidates.isEmpty()) throw IOException("没有可用的图片地址")
        var last: Exception? = null
        for (u in candidates) {
            try {
                val req = Request.Builder().url(u)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 GoMusic")
                    .header("Referer", "https://music.163.com/")
                    .build()
                val bytes = Http.downloadClient.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    val b = r.body?.bytes() ?: throw IOException("空响应")
                    if (b.size < 1024) throw IOException("响应过小（${b.size} 字节）")
                    b
                }
                val ext = imageExt(bytes) ?: throw IOException("响应不是图片")
                val mime = when (ext) {
                    "png" -> "image/png"
                    "webp" -> "image/webp"
                    "gif" -> "image/gif"
                    else -> "image/jpeg"
                }
                val (uri, f) = openOut(ctx, "图片", "${safe(name)}.$ext", mime)
                val os = stream(ctx, uri, f) ?: throw IOException("无法写入下载目录")
                try {
                    os.use { it.write(bytes) }
                } catch (e: Exception) {
                    uri?.let { runCatching { ctx.contentResolver.delete(it, null, null) } }
                    throw e
                }
                finish(ctx, uri)
                return uriText(uri, f)
            } catch (e: Exception) {
                last = e
            }
        }
        throw IOException(last?.message ?: "所有图片地址均不可用")
    }

    /** 按魔数判断图片格式，避免把 403 的 HTML / JSON 错误页存成 .jpg */
    private fun imageExt(b: ByteArray): String? = when {
        b.size > 2 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "jpg"
        b.size > 4 && b[0] == 0x89.toByte() && b[1] == 0x50.toByte() -> "png"
        b.size > 3 && b[0] == 0x47.toByte() && b[1] == 0x49.toByte() -> "gif"
        b.size > 12 &&
            String(b, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(b, 8, 4, Charsets.US_ASCII) == "WEBP" -> "webp"
        else -> null
    }

    /** 带 UA / Referer 取封面字节，http 明文先升 https，失败再退原地址 */
    private fun fetchCoverBytes(raw: String): ByteArray? {
        val secure = if (raw.startsWith("http://")) "https://" + raw.removePrefix("http://") else raw
        listOf(secure, raw).distinct().forEach { u ->
            val b = runCatching {
                val req = Request.Builder().url(u)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 GoMusic")
                    .header("Referer", "https://music.163.com/")
                    .build()
                Http.client.newCall(req).execute().use { r ->
                    if (r.isSuccessful) r.body?.bytes() else null
                }
            }.getOrNull()
            if (b != null && b.size > 1024) return b
        }
        return null
    }

    /** 26.11.96：专辑图片转 webp。大图先降采样到 1024 以内，避免解码 OOM */
    private fun toWebp(bytes: ByteArray): ByteArray? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) sample *= 2
        val opt = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opt) ?: return@runCatching null
        val out = ByteArrayOutputStream()
        val ok = bmp.compress(Bitmap.CompressFormat.WEBP, 90, out)
        bmp.recycle()
        out.toByteArray().takeIf { ok && it.isNotEmpty() }
    }.getOrNull()

    /** 本地音乐（设备音频 / 导入歌单）的 meta 放应用私有目录，不污染公共下载目录 */
    private fun localMetaFile(ctx: Context, ssid: String) =
        File(ctx.filesDir, "localmeta_${ssid.hashCode()}.json")

    fun localMeta(ctx: Context, ssid: String): DownloadMeta? = runCatching {
        val f = localMetaFile(ctx, ssid)
        if (f.isFile) Http.json.decodeFromString<DownloadMeta>(f.readText()) else null
    }.getOrNull()

    fun saveLocalMeta(ctx: Context, ssid: String, meta: DownloadMeta) {
        runCatching { localMetaFile(ctx, ssid).writeText(Http.json.encodeToString(meta)) }
    }

    /**
     * 26.11.96：下载一首歌的指定音质，完成后写 meta 元信息。
     *
     * 流程：音频（用户选的档位）→ 专辑图片转 webp → yrc（优先）/ lrc →
     * meta.json（含专辑名、歌手名、在线查到的网易云 id、歌词原文、封面引用）。
     * 在线查找（resolveSongId / song/detail / lyric/new）全部包了异常兜底，
     * 任何一步失败都不影响音频落盘，只是 meta 里对应字段为空。
     */
    fun download(
        ctx: Context,
        song: Song,
        quality: String,
        onProgress: ((readBytes: Long, totalBytes: Long) -> Unit)? = null,
    ): DownloadRecord {
        val nmId = neteaseIdOf(song.ssid) ?: song.nmId.takeIf { it > 0L }
        // ① 在线查找信息：本地音乐按「歌名 + 歌手」搜出网易云 id，再取权威详情
        var resolvedId = nmId ?: 0L
        if (resolvedId <= 0L) {
            resolvedId = runCatching { Netease.resolveSongId(song.title, song.artist) }.getOrDefault(0L)
        }
        val online = if (resolvedId > 0L)
            runCatching { Netease.onlineSong(resolvedId) }.getOrNull() else null
        val info = if (online != null) song.copy(
            title = song.title.ifBlank { online.title },
            artist = song.artist.ifBlank { online.artist },
            album = song.album.ifBlank { online.album },
            coverUrl = song.coverUrl?.takeIf { it.isNotBlank() } ?: online.coverUrl,
        ) else song

        // ② 取地址并带回实际拿到的档位（请求 lossless 可能降档到 exhigh）
        var nmReal = quality
        val url = if (nmId != null) {
            val hit = Netease.audioWithLevel(nmId, quality)
                ?: throw IOException("网易云没有可用音源")
            nmReal = hit.second
            hit.first
        } else {
            throw IOException(
                "没有可用在线音频：旧曲库源站已移除，仅网易云歌曲可下载；本地文件请直接播放"
            )
        }
        // 26.11.97：文件名一律带「实际拿到的档位」，且用与界面同一个标签函数。
        // 以前只在同歌已有别的音质时才带后缀、后缀写英文 key，界面却显示另一套
        // 中文名；再叠加档位映射 bug，就出现「文件名音质 ≠ 真实音质」。
        val base = safe("${info.artist} - ${info.title} [${qualityLabel(nmReal)}]")
        val ext = url.substringBefore('?').substringAfterLast('.', "mp3")
            .takeIf { it.length in 2..4 } ?: "mp3"

        // 1. 音频（用户选择的音质）
        val (au, af) = openOut(ctx, AUDIO_DIR, "$base.$ext", "audio/$ext")
        val os = stream(ctx, au, af) ?: throw IOException("无法写入下载目录")
        os.use { Http.fetch(url, it, onProgress) }
        finish(ctx, au)
        val audioRef = uriText(au, af)

        // 2. 专辑图片 → webp
        var coverRef = ""
        var coverWebp = false
        // 26.11.97：原图字节留一份写进音频文件的 ID3 封面帧（webp 另存用于 App 内显示）
        var coverOriginal: ByteArray? = null
        val coverUrl = Http.abs(info.coverUrl)
        if (!coverUrl.isNullOrBlank()) {
            val bytes = fetchCoverBytes(coverUrl)
            if (bytes != null) {
                coverOriginal = bytes
                val w = toWebp(bytes)
                if (w != null) {
                    coverRef = write(ctx, COVER_DIR, "$base.webp", "image/webp", w)
                    coverWebp = coverRef.isNotBlank()
                }
                // 转码失败（解码不了 / 系统不支持）时退回原图，不让封面整个丢失
                if (!coverWebp) {
                    coverRef = write(ctx, COVER_DIR, "$base.jpg", "image/jpeg", bytes)
                }
            }
        }

        // 3. 歌词：yrc 优先，其次 lrc，再退老接口 / 本地歌词
        var yrcRaw = ""
        var lrcRaw = ""
        if (resolvedId > 0L) {
            val raw = runCatching { Netease.lyricRawNew(resolvedId) }.getOrNull()
            if (raw != null) { yrcRaw = raw.first; lrcRaw = raw.second }
            if (lrcRaw.isBlank()) {
                lrcRaw = runCatching { Netease.lyric(resolvedId) }.getOrDefault("")
            }
        }
        if (lrcRaw.isBlank()) {
            lrcRaw = runCatching {
                LocalAudio.loadLyric(ctx, song.ssid, song.audioUri)
            }.getOrDefault("")
        }
        // rec.lyric 必须是标准 LRC（行级歌词链路按它解析），逐字 yrc 单独存
        val lrcRef = if (lrcRaw.isNotBlank())
            write(ctx, LYRIC_DIR, "$base.lrc", "application/octet-stream", lrcRaw.toByteArray()) else ""
        val yrcRef = if (yrcRaw.isNotBlank())
            write(ctx, LYRIC_DIR, "$base.yrc", "application/octet-stream", yrcRaw.toByteArray()) else ""

        // 4. meta 元信息：yrc / lrc 原文 + webp 封面 + 专辑名 / 歌手名 / 网易云 id
        val rec = DownloadRecord(
            ssid = song.ssid,
            title = info.title,
            artist = info.artist,
            album = info.album,
            quality = nmReal,
            audio = audioRef,
            cover = coverRef,
            lyric = lrcRef,
            yrc = yrcRef,
            nmId = resolvedId,
            meta = "",
            time = System.currentTimeMillis(),
        )
        val baseMeta = DownloadMeta(
            ssid = song.ssid,
            title = info.title,
            artist = info.artist,
            album = info.album,
            nmId = resolvedId,
            quality = nmReal,
            audioUrl = url,
            cover = coverRef,
            coverWebp = coverWebp,
            yrc = yrcRaw,
            lrc = lrcRaw,
            yrcRef = yrcRef,
            lrcRef = lrcRef,
            time = rec.time,
        )
        // 26.11.97：把标题 / 歌手 / 专辑 / 网易云 id / 实际档位 / yrc / lrc /
        // 封面写进音频文件自身的 ID3v2.4 标签，播放端直接从文件读回。
        // 写失败不影响下载：sidecar JSON 仍是完整兜底。
        // 只有「URL 明确是 .mp3」才前置 ID3：无扩展名的 CDN 地址可能实际是
        // FLAC / M4A，往容器头部塞 ID3 会把文件弄坏，那种情况只留 sidecar JSON。
        val canTag = ext.equals("mp3", ignoreCase = true) &&
            url.substringBefore('?').lowercase().endsWith(".mp3")
        val embedded = if (canTag) SongTags.embed(ctx, audioRef, baseMeta, coverOriginal) else false
        val meta = baseMeta.copy(tagsWritten = embedded)
        val metaRef = write(
            ctx, META_DIR, "$base.json", "application/json",
            Http.json.encodeToString(meta).toByteArray(),
        )
        // 同一份 meta 也落到应用私有目录：播放本地音乐（设备音频 / 导入歌单）
        // 时按 ssid 读它，就能拿到网易云 id 去在线查歌词 / 信息。
        saveLocalMeta(ctx, song.ssid, meta)
        return rec.copy(meta = metaRef)
    }

    /**
     * 本地音频地址。同一首歌可能下载了多个音质，这里按 [quality] 精确匹配；
     * 没下载这个音质时，退而用已下载里最接近的一档。
     */
    fun audioUri(ctx: Context, ssid: String, quality: String = ""): Uri? {
        val recs = Prefs(ctx).downloads.filter { it.ssid == ssid && it.audio.isNotBlank() }
        if (recs.isEmpty()) return null
        val rec = recs.firstOrNull { it.quality == quality }
            ?: recs.minByOrNull { kotlin.math.abs(Http.rank(it.quality) - Http.rank(quality)) }
            ?: return null
        return rec.audio.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
    }

    /** 某首歌已经下载了哪些音质 */
    fun qualitiesOf(ctx: Context, ssid: String): List<String> =
        Prefs(ctx).downloads.filter { it.ssid == ssid && it.audio.isNotBlank() }
            .map { it.quality }.filter { it.isNotBlank() }.distinct()

    /** 标签读取缓存：列表 getter 会反复组合，避免每次都去读一遍文件头 */
    private val tagCache = java.util.concurrent.ConcurrentHashMap<String, SongTags.TagInfo>()

    /** 26.11.97：播放 / 离线列表读取歌曲文件自身的元数据 */
    fun tagsOf(ctx: Context, rec: DownloadRecord): SongTags.TagInfo? {
        if (rec.audio.isBlank()) return null
        return tagCache[rec.audio] ?: runCatching {
            SongTags.read(ctx, rec.audio)
        }.getOrNull()?.also { tagCache[rec.audio] = it }
    }

    /** 读一条下载记录的 meta JSON，失败退回私有目录那份 */
    fun readMeta(ctx: Context, rec: DownloadRecord): DownloadMeta? = runCatching {
        val t = readText(ctx, rec.meta)
        if (t.isNotBlank()) Http.json.decodeFromString<DownloadMeta>(t)
        else localMeta(ctx, rec.ssid)
    }.getOrNull() ?: localMeta(ctx, rec.ssid)

    /** 已下载的歌曲转换成列表用的 Song（同 ssid 多音质只留一条，避免列表 key 重复） */
    fun songs(recs: List<DownloadRecord>): List<Song> =
        songs(null, recs)

    /**
     * 26.11.97：有 Context 时优先用音频文件里的 ID3 标签，读不到再用下载记录。
     * 这样离线主页 / 歌单显示的标题、歌手、专辑与「播放歌曲读到的元数据」同源。
     */
    fun songs(ctx: Context?, recs: List<DownloadRecord>): List<Song> =
        recs.distinctBy { it.ssid }.map { rec ->
            val t = if (ctx != null) tagsOf(ctx, rec) else null
            Song(
                ssid = rec.ssid,
                title = t?.title?.takeIf { it.isNotBlank() } ?: rec.title,
                artist = t?.artist?.takeIf { it.isNotBlank() } ?: rec.artist,
                album = t?.album?.takeIf { it.isNotBlank() } ?: rec.album,
                coverUrl = rec.cover.ifBlank { null },
                nmId = if (t != null && t.nmId > 0L) t.nmId else rec.nmId,
            )
        }

    /**
     * 把译文按「逻辑行顺序」存成一份 JSON 文件，随下载一起保存。
     *
     * 不写进 .lrc：译文是按逻辑行对齐的，而 LRC 是按时间轴逐行的，
     * 硬塞回去会让自带译文（同时间戳双行）与接口译文混在一起错位。
     * 独立文件 + 在下载记录里留引用，离线播放时读回来按同一份歌词对齐。
     */
    fun writeTrans(ctx: Context, song: Song, lines: List<String>): String {
        if (lines.isEmpty() || lines.all { it.isBlank() }) return ""
        val body = buildString {
            append('[')
            lines.forEachIndexed { i, v -> if (i > 0) append(','); append(quote(v)) }
            append(']')
        }
        val base = safe("${song.artist} - ${song.title}")
        return write(ctx, TRANS_DIR, "$base.trans.json", "application/json", body.toByteArray())
    }

    /** 读取随下载保存的译文；文件丢失或格式不对时返回空列表 */
    fun readTrans(ctx: Context, ref: String): List<String> {
        val t = readText(ctx, ref)
        if (t.isBlank()) return emptyList()
        return runCatching {
            val arr = Http.json.parseToJsonElement(t) as? kotlinx.serialization.json.JsonArray
            arr?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
                ?: emptyList()
        }.getOrDefault(emptyList())
    }

    /** JSON 字符串转义：译文里可能有引号、换行 */
    private fun quote(s: String): String {
        val sb = StringBuilder(s.length + 8).append('"')
        for (c in s) when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c == '\t' -> sb.append("\\t")
            c < ' ' -> sb.append("\\u%04x".format(c.code))
            else -> sb.append(c)
        }
        return sb.append('"').toString()
    }

    /** 读取本地歌词 / 信息文本 */
    fun readText(ctx: Context, ref: String): String {
        if (ref.isBlank()) return ""
        return runCatching {
            val u = Uri.parse(ref)
            val bytes = if (u.scheme == "content" || u.scheme == "file") {
                ctx.contentResolver.openInputStream(u)?.use { it.readBytes() }
            } else {
                u.path?.let { File(it).takeIf { f -> f.exists() }?.readBytes() }
            }
            bytes?.decodeToString() ?: ""
        }.getOrDefault("")
    }

    /**
     * 删掉一条下载记录对应的文件。
     *
     * 音频与信息文件是「每音质一份」，直接删；
     * 封面 / 歌词是整首歌共用的，只有没有其他音质引用时才删，
     * 否则会把同一首歌另一个音质的封面一起删掉。
     */
    fun deleteRecord(ctx: Context, rec: DownloadRecord) {
        val others = Prefs(ctx).downloads.filter { it.ssid == rec.ssid && it.quality != rec.quality }
        listOf(rec.audio, rec.meta).forEach { ref -> deleteRef(ctx, ref) }
        // 译文是整首歌共用的：同一 ssid 的每条下载记录都记着同一个引用，
        // 删到只剩这一条时才真的删文件
        listOf(rec.cover, rec.lyric, rec.yrc, rec.trans).forEach { ref ->
            if (ref.isBlank()) return@forEach
            if (others.none {
                    it.cover == ref || it.lyric == ref || it.yrc == ref || it.trans == ref
                }) deleteRef(ctx, ref)
        }
    }

    private fun deleteRef(ctx: Context, ref: String) {
        if (ref.isBlank()) return
        runCatching {
            val u = Uri.parse(ref)
            if (u.scheme == "content") ctx.contentResolver.delete(u, null, null)
            else u.path?.let { File(it).delete() }
        }
    }
}
