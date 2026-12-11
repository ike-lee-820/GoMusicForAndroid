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
    /** 旧版 sidecar meta 文件；26.11.98 起不再生成，元信息已内嵌进音频文件 */
    val meta: String = "",
    /** 26.11.98：DownloadMeta JSON 直接存在索引里，容器不支持内嵌时兜底 */
    val metaInline: String = "",
    val time: Long = 0L,
)

/**
 * 26.11.98：随下载写入**单个音频文件**里的 meta 元信息。
 *
 * FLAC 里是 VORBIS_COMMENT + PICTURE，MP3 里是 ID3v2.4，
 * 第三方播放器直接认 TITLE / ARTIST / ALBUM / UNSYNCEDLYRICS / 封面。
 * [cover] 只是 App 私有缓存缩略图的引用，不写进标签；[yrc] / [lrc] / [trans]
 * 都在标签里自包含，不再产生 .lrc / .yrc / .json / .webp 旁文件。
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
    /** 26.12.12：/lyric/new 的多语言轨，下载时一并存进文件，离线也有罗马音/译文 */
    val ytlrc: String = "",
    val yromalrc: String = "",
    val tlyric: String = "",
    val romalrc: String = "",
    val yrcRef: String = "",
    val lrcRef: String = "",
    /** 26.11.97/98：是否已把以上信息写进音频文件自身 */
    val tagsWritten: Boolean = false,
    /** 内嵌容器：flac / mp3 / 空 */
    val container: String = "",
    /** 内嵌封面的 mime */
    val coverMime: String = "",
    /** 26.11.98：译文 JSON 数组字符串，也一并写进同一个音频文件 */
    val trans: String = "",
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
try {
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
} catch (e: Throwable) { Robustness.log("Downloads.openOut", e); throw e }
    }

    private fun stream(ctx: Context, u: Uri?, f: File?): OutputStream? =
        runCatching { u?.let { ctx.contentResolver.openOutputStream(it) } ?: f?.outputStream() }.getOrNull()

    private fun finish(ctx: Context, u: Uri?) {
try {
        if (u == null || Build.VERSION.SDK_INT < 29) return
        runCatching {
            val v = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            ctx.contentResolver.update(u, v, null, null)
        }
} catch (e: Throwable) { Robustness.log("Downloads.finish", e); throw e }
    }

    private fun uriText(u: Uri?, f: File?): String =
        u?.toString() ?: f?.let { Uri.fromFile(it).toString() } ?: ""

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
try {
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
} catch (e: Throwable) { Robustness.log("Downloads.saveImage", e); throw e }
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
try {
        // 26.12.7：与长按保存共用同一套高清取图逻辑。
        // 旧版是「hdCoverUrl(2000) → 不带参数原图 → 原地址」哪个先返回就存哪个，
        // 而 picUrl 常带 ?param=300y300，第一个成功响应往往就是 300×300 低清图。
        // 现在按 1000/1500/2000/3000 档逐个试并解码校验真实尺寸，
        // 短边 ≥1000 才采用；全都不足时保留最大的一张。
        val bytes = bestCoverBytes(urls)
            ?: throw IOException("所有图片地址均不可用或不是图片")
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
} catch (e: Throwable) { Robustness.log("Downloads.saveImageSmart", e); throw e }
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
try {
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
} catch (e: Throwable) { Robustness.log("Downloads.fetchCoverBytes", e); throw e }
    }

    /**
     * 26.11.98：内嵌封面统一成 JPG/PNG 原图字节。
     *
     * 第三方播放器对 FLAC PICTURE 的 image/webp、image/gif 支持参差，
     * 这两种一律解码后压成 JPEG；其余按魔数原样内嵌，不重编码、不降质。
     */
    private fun normalizeCover(bytes: ByteArray): ByteArray {
try {
        val ext = imageExt(bytes)
        if (ext == "jpg" || ext == "png") return bytes
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > 2000 || bounds.outHeight / sample > 2000) sample *= 2
            val opt = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opt)
                ?: return@runCatching bytes
            val out = ByteArrayOutputStream()
            val ok = bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
            bmp.recycle()
            if (ok && out.size() > 0) out.toByteArray() else bytes
        }.getOrDefault(bytes)
} catch (e: Throwable) { Robustness.log("Downloads.normalizeCover", e); throw e }
    }

    /** 本地音乐（设备音频 / 导入歌单）的 meta 放应用私有目录，不污染公共下载目录 */
    private fun localMetaFile(ctx: Context, ssid: String) =
        File(ctx.filesDir, "localmeta_${ssid.hashCode()}.json")

    fun localMeta(ctx: Context, ssid: String): DownloadMeta? = runCatching {
        val f = localMetaFile(ctx, ssid)
        if (f.isFile) Http.json.decodeFromString<DownloadMeta>(f.readText()) else null
    }.getOrNull()

    fun saveLocalMeta(ctx: Context, ssid: String, meta: DownloadMeta) {
try {
        runCatching { localMetaFile(ctx, ssid).writeText(Http.json.encodeToString(meta)) }
} catch (e: Throwable) { Robustness.log("Downloads.saveLocalMeta", e); throw e }
    }

    /**
     * 26.11.98：下载一首歌的指定音质，**只产出一个音频文件**。
     *
     * 流程：音频先下到私有临时文件 → 按魔数识别真实容器（fLaC / ID3 / ftyp…）
     * → 取封面、yrc/lrc → 把全部 meta 写进这个文件的 FLAC VORBIS_COMMENT +
     * PICTURE（MP3 则 ID3v2.4）→ 再以正确扩展名一次性写入公共下载目录。
     *
     * 不再写 封面 / 歌词 / 歌曲信息 / 翻译 任何旁文件，换设备拷走这一个 .flac，
     * 其它播放器也能读到歌名、歌手、专辑、歌词和封面。
     */
    fun download(
        ctx: Context,
        song: Song,
        quality: String,
        onProgress: ((readBytes: Long, totalBytes: Long) -> Unit)? = null,
        /**
         * 26.12.39：调用方已经拿到的真实直链（边听边缓存从播放缓存导出时用），
         * 传了就不再走 Netease.audioWithLevel / InsertLib.playUrlWithLevel。
         */
        urlOverride: String? = null,
        /**
         * 26.12.39：已经完整的音频字节（从播放 SimpleCache 只读导出）。
         * 传了就直接复制，不再 Http.fetch 重新下一遍 —— 零额外带宽。
         */
        audioSource: File? = null,
    ): DownloadRecord {
        val nmId = neteaseIdOf(song.ssid) ?: song.nmId.takeIf { it > 0L }
        val inserted = InsertLib.isInsert(song.ssid)
        var resolvedId = nmId ?: 0L
        // 索引歌曲自带直链和 TTML，不要按歌名去网易云搜一个不相干的 id
        // 26.12.39：边听边缓存已有完整音频与曲库信息，别再发补名 / 补 id 请求
        if (!inserted && audioSource == null && resolvedId <= 0L) {
            resolvedId = runCatching { Netease.resolveSongId(song.title, song.artist) }.getOrDefault(0L)
        }
        // 26.12.39：从播放缓存导出时也要补封面（曲库 Song 常不带 coverUrl），
        // 其余补名 / 补 id 请求仍跳过，别拖慢另存。
        val online = if (!inserted && resolvedId > 0L &&
            (audioSource == null || song.coverUrl.isNullOrBlank()))
            runCatching { Netease.onlineSong(resolvedId) }.getOrNull() else null
        val info = if (online != null) song.copy(
            title = song.title.ifBlank { online.title },
            artist = song.artist.ifBlank { online.artist },
            album = song.album.ifBlank { online.album },
            coverUrl = song.coverUrl?.takeIf { it.isNotBlank() } ?: online.coverUrl,
        ) else song

        var nmReal = quality
        // 26.12.39：urlOverride 命中时 nmReal 保持请求的档位，不再重解析
        val url = urlOverride?.takeIf { it.isNotBlank() } ?: when {
            // 26.12.18：插入曲库按所选档位取 playLinks，缺档自动降到实际档位
            inserted -> {
                val hit = InsertLib.playUrlWithLevel(song.ssid, quality)
                    ?: throw IOException("没有可用音源")
                nmReal = hit.second
                hit.first
            }
            nmId != null -> {
                val hit = Netease.audioWithLevel(nmId, quality)
                    ?: throw IOException("网易云没有可用音源")
                nmReal = hit.second
                hit.first
            }
            else -> throw IOException(
                "没有可用在线音频：旧曲库源站已移除，仅网易云歌曲可下载；本地文件请直接播放"
            )
        }
        // 26.12.20：索引歌曲的档位名只是占位，文件名后缀用直链探测出的真实规格
        val qLabel = if (inserted)
            InsertLib.probeUrl(url)?.label(false) ?: qualityLabel(nmReal)
        else qualityLabel(nmReal)
        val base = safe("${info.artist} - ${info.title} [${qLabel}]")

        // 1. 音频先落私有临时文件：按真实魔数定扩展名，避免无扩展名 CDN 的 flac 存成 .mp3
        val tmpRaw = File(ctx.cacheDir, "dl_${System.nanoTime()}.bin")
        try {
            if (audioSource != null && audioSource.isFile && audioSource.length() > 0) {
                // 26.12.39：从播放缓存导出的整首字节，直接复制，零额外带宽
                audioSource.inputStream().use { i ->
                    tmpRaw.outputStream().use { o -> i.copyTo(o) }
                }
                onProgress?.invoke(tmpRaw.length(), tmpRaw.length())
            } else {
                tmpRaw.outputStream().use { Http.fetch(url, it, onProgress) }
            }
            val fmt = SongTags.detect(tmpRaw)
            val ext = fmt.ext

            // 2. 封面原图（App 私有缓存一份缩略图只用于列表显示，不是交付文件）
            var coverBytes: ByteArray? = null
            val coverUrl = Http.abs(info.coverUrl)
            if (!coverUrl.isNullOrBlank()) {
                fetchCoverBytes(coverUrl)?.let { coverBytes = normalizeCover(it) }
            }
            val coverMime = SongTags.imageMime(coverBytes)
            val coverRef = SongTags.ensureCover(ctx, song.ssid, coverBytes, coverMime).orEmpty()

            // 3. 歌词：26.12.12 起取 /lyric/new 的**全部六轨原文**。
            // 以前只存 yrc+lrc，罗马音（yromalrc/romalrc）与原版译文
            // （ytlrc/tlyric）在下载这一刻就丢了，本地/离线播放自然没有罗马音。
            var yrcRaw = ""
            var lrcRaw = ""
            var ytlrcRaw = ""
            var yromalrcRaw = ""
            var tlyricRaw = ""
            var romalrcRaw = ""
            if (inserted) {
                // 26.12.18：TTML → LRC + 逐字 YRC，一起写进单文件标签
                val (lrc, yrc) = InsertLib.lyricTracks(song.ssid)
                lrcRaw = lrc
                yrcRaw = yrc
            } else if (resolvedId > 0L) {
                val raw = runCatching { Netease.lyricRawAll(resolvedId) }.getOrNull()
                if (raw != null) {
                    yrcRaw = raw.yrc
                    lrcRaw = raw.lrc
                    ytlrcRaw = raw.ytlrc
                    yromalrcRaw = raw.yromalrc
                    tlyricRaw = raw.tlyric
                    romalrcRaw = raw.romalrc
                }
                if (lrcRaw.isBlank()) {
                    lrcRaw = runCatching { Netease.lyric(resolvedId) }.getOrDefault("")
                }
            }
            if (lrcRaw.isBlank()) {
                lrcRaw = runCatching {
                    LocalAudio.loadLyric(ctx, song.ssid, song.audioUri)
                }.getOrDefault("")
            }
            // 26.12.10：写进 FLAC/ID3 的 LYRICS/SYNCEDLYRICS 必须是标准 LRC。
            // 以前若 API 把 yrc 的 JSON 制作信息行当作 lrc 返回，整段 JSON 会
            // 被写进歌词字段，之后本地播放就显示满屏 JSON。yrcRaw 保留原文，
            // 它本来就是给逐字模型用的 YRC 字段。
            lrcRaw = LyricNormalize.normalize(lrcRaw)

            val time = System.currentTimeMillis()
            val baseMeta = DownloadMeta(
                ssid = song.ssid,
                title = info.title,
                artist = info.artist,
                album = info.album,
                nmId = resolvedId,
                quality = nmReal,
                audioUrl = url,
                cover = coverRef,
                coverWebp = false,
                yrc = yrcRaw,
                lrc = lrcRaw,
                ytlrc = ytlrcRaw,
                yromalrc = yromalrcRaw,
                tlyric = tlyricRaw,
                romalrc = romalrcRaw,
                time = time,
            )
            // 4. 元信息合并进这同一个音频文件；失败也不影响音频落盘
            val embedded = SongTags.tagFile(tmpRaw, baseMeta, coverBytes, coverMime)
            val meta = baseMeta.copy(tagsWritten = embedded)

            // 5. 单文件写入公共下载目录
            val (au, af) = openOut(ctx, AUDIO_DIR, "$base.$ext", fmt.mime)
            val os = stream(ctx, au, af) ?: throw IOException("无法写入下载目录")
            os.use { tmpRaw.inputStream().use { i -> i.copyTo(os) } }
            finish(ctx, au)
            val audioRef = uriText(au, af)

            return DownloadRecord(
                ssid = song.ssid,
                title = info.title,
                artist = info.artist,
                album = info.album,
                quality = nmReal,
                audio = audioRef,
                cover = coverRef,
                lyric = "",
                yrc = "",
                nmId = resolvedId,
                meta = "",
                metaInline = Http.json.encodeToString(meta),
                time = time,
            )
        } finally {
            runCatching { tmpRaw.delete() }
        }
    }
    /**
     * 本地音频地址。同一首歌可能下载了多个音质，这里按 [quality] 精确匹配；
     * 没下载这个音质时，退而用已下载里最接近的一档。
     */
    fun audioUri(ctx: Context, ssid: String, quality: String = ""): Uri? {
try {
        val recs = Prefs(ctx).downloads.filter { it.ssid == ssid && it.audio.isNotBlank() }
        if (recs.isEmpty()) return null
        val rec = recs.firstOrNull { it.quality == quality }
            ?: recs.minByOrNull { kotlin.math.abs(Http.rank(it.quality) - Http.rank(quality)) }
            ?: return null
        return rec.audio.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
} catch (e: Throwable) { Robustness.log("Downloads.audioUri", e); throw e }
    }

    /** 某首歌已经下载了哪些音质 */
    fun qualitiesOf(ctx: Context, ssid: String): List<String> =
        Prefs(ctx).downloads.filter { it.ssid == ssid && it.audio.isNotBlank() }
            .map { it.quality }.filter { it.isNotBlank() }.distinct()

    /** 标签读取缓存：列表 getter 会反复组合，避免每次都去读一遍文件头 */
    private val tagCache = java.util.concurrent.ConcurrentHashMap<String, SongTags.TagInfo>()

    /** 26.11.98：播放 / 离线列表读取歌曲文件自身（FLAC / MP3）的元数据 */
    fun tagsOf(ctx: Context, rec: DownloadRecord): SongTags.TagInfo? {
try {
        if (rec.audio.isBlank()) return null
        return tagCache[rec.audio] ?: runCatching {
            SongTags.read(ctx, rec.audio)
        }.getOrNull()?.also { tagCache[rec.audio] = it }
} catch (e: Throwable) { Robustness.log("Downloads.tagsOf", e); throw e }
    }

    /** 译文回写后让标签缓存失效 */
    fun invalidateTags(audioRef: String) { tagCache.remove(audioRef) }

    /** 读 meta：索引内联 JSON → 音频内嵌标签 → 旧版 sidecar */
    fun readMeta(ctx: Context, rec: DownloadRecord): DownloadMeta? {
try {
        if (rec.metaInline.isNotBlank()) {
            val m = runCatching {
                Http.json.decodeFromString<DownloadMeta>(rec.metaInline)
            }.getOrNull()
            if (m != null) return m
        }
        val fromTag = runCatching {
            tagsOf(ctx, rec)?.metaJson?.takeIf { it.isNotBlank() }
                ?.let { Http.json.decodeFromString<DownloadMeta>(it) }
        }.getOrNull()
        if (fromTag != null) return fromTag
        return runCatching {
            val t = readText(ctx, rec.meta)
            if (t.isNotBlank()) Http.json.decodeFromString<DownloadMeta>(t) else null
        }.getOrNull() ?: localMeta(ctx, rec.ssid)
} catch (e: Throwable) { Robustness.log("Downloads.readMeta", e); throw e }
    }

    /** 已下载的歌曲转换成列表用的 Song（同 ssid 多音质只留一条，避免列表 key 重复） */
    fun songs(recs: List<DownloadRecord>): List<Song> =
        songs(null, recs)

    /**
     * 26.11.98：有 Context 时优先用音频文件内嵌的标签，读不到再用下载记录；
     * 封面缩略图从 PICTURE 重建到 App 私有缓存（可丢、可重建，不是交付文件）。
     */
    fun songs(ctx: Context?, recs: List<DownloadRecord>): List<Song> =
        recs.distinctBy { it.ssid }.map { rec ->
            val t = if (ctx != null) tagsOf(ctx, rec) else null
            val cover = if (ctx != null && t?.cover != null) {
                SongTags.ensureCover(ctx, rec.ssid, t.cover, t.coverMime)
            } else null
            Song(
                ssid = rec.ssid,
                title = t?.title?.takeIf { it.isNotBlank() } ?: rec.title,
                artist = t?.artist?.takeIf { it.isNotBlank() } ?: rec.artist,
                album = t?.album?.takeIf { it.isNotBlank() } ?: rec.album,
                coverUrl = (cover ?: rec.cover).ifBlank { null },
                nmId = if (t != null && t.nmId > 0L) t.nmId else rec.nmId,
            )
        }

    /**
     * 26.11.98：译文不再另存 .trans.json，直接改写同一个音频文件的
     * GOMUSIC_TRANS / GOMUSIC_META 标签，保持「一个文件」。
     */
    fun writeTrans(ctx: Context, song: Song, lines: List<String>): String {
try {
        if (lines.isEmpty() || lines.all { it.isBlank() }) return ""
        val body = buildString {
            append('[')
            lines.forEachIndexed { i, v -> if (i > 0) append(','); append(quote(v)) }
            append(']')
        }
        val rec = Prefs(ctx).downloads.firstOrNull {
            it.ssid == song.ssid && it.audio.isNotBlank()
        } ?: return ""
        val meta = (readMeta(ctx, rec) ?: DownloadMeta(ssid = song.ssid)).copy(trans = body)
        return if (SongTags.updateInline(ctx, rec.audio, meta)) rec.audio else ""
} catch (e: Throwable) { Robustness.log("Downloads.writeTrans", e); throw e }
    }

    /** 读取译文：优先从音频标签读，旧记录仍兼容独立文件 */
    fun readTrans(ctx: Context, ref: String): List<String> {
try {
        if (ref.isBlank()) return emptyList()
        val tag = runCatching { SongTags.read(ctx, ref) }.getOrNull()
        // ref 现在就是那一个音频文件：解析不出标签也不要把整段 FLAC 当文本读
        // content:// 也可能是旧版 .trans.json，必须确认它就是某条下载的音频
        val looksAudio = ref.substringBefore('?').lowercase().let {
            it.endsWith(".flac") || it.endsWith(".mp3") || it.endsWith(".m4a") ||
                it.endsWith(".ogg")
        } || Prefs(ctx).downloads.any { it.audio == ref }
        var t = tag?.transJson.orEmpty()
        if (t.isBlank() && looksAudio) {
            // 26.11.99：M4A/OGG 或标签没写成时，译文仍在下载索引的 metaInline 里
            val rec = Prefs(ctx).downloads.firstOrNull { it.audio == ref }
            if (rec != null) t = readMeta(ctx, rec)?.trans.orEmpty()
        }
        if (t.isBlank() && !looksAudio) t = readText(ctx, ref)
        if (t.isBlank()) return emptyList()
        return runCatching {
            val arr = Http.json.parseToJsonElement(t) as? kotlinx.serialization.json.JsonArray
            arr?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
                ?: emptyList()
        }.getOrDefault(emptyList())
} catch (e: Throwable) { Robustness.log("Downloads.readTrans", e); throw e }
    }

    /** JSON 字符串转义：译文里可能有引号、换行 */
    private fun quote(s: String): String {
try {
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
} catch (e: Throwable) { Robustness.log("Downloads.quote", e); throw e }
    }

    /** 读取本地歌词 / 信息文本 */
    fun readText(ctx: Context, ref: String): String {
try {
        if (ref.isBlank()) return ""
        return runCatching {
            val u = Uri.parse(ref)
            val bytes = if (u.scheme == "content" || u.scheme == "file") {
                ctx.contentResolver.openInputStream(u)?.use { it.readBytes() }
            } else {
                u.path?.let { File(it).takeIf { f -> f.exists() }?.readBytes() }
            }
            // 26.12.41：旧歌词文件可能是 GBK / UTF-16，统一按 BOM + 乱码评分解码
            bytes?.let { LocalLyricText.decode(it) } ?: ""
        }.getOrDefault("")
} catch (e: Throwable) { Robustness.log("Downloads.readText", e); throw e }
    }

    /**
     * 删掉一条下载记录对应的文件。
     *
     * 音频与信息文件是「每音质一份」，直接删；
     * 封面 / 歌词是整首歌共用的，只有没有其他音质引用时才删，
     * 否则会把同一首歌另一个音质的封面一起删掉。
     */
    fun deleteRecord(ctx: Context, rec: DownloadRecord) {
try {
        val others = Prefs(ctx).downloads.filter { it.ssid == rec.ssid && it.quality != rec.quality }
        invalidateTags(rec.audio)
        listOf(rec.audio, rec.meta).forEach { ref -> deleteRef(ctx, ref) }
        // 26.11.98：rec.trans 现在就是 audioRef（译文内嵌），别把它当独立文件再删；
        // cover 是 App 私有缩略图缓存，同 ssid 其它音质还在用时保留。
        listOf(rec.cover, rec.lyric, rec.yrc, rec.trans).forEach { ref ->
            if (ref.isBlank() || ref == rec.audio) return@forEach
            if (others.none {
                    it.cover == ref || it.lyric == ref || it.yrc == ref || it.trans == ref
                }) deleteRef(ctx, ref)
        }
} catch (e: Throwable) { Robustness.log("Downloads.deleteRecord", e); throw e }
    }

    private fun deleteRef(ctx: Context, ref: String) {
try {
        if (ref.isBlank()) return
        runCatching {
            val u = Uri.parse(ref)
            if (u.scheme == "content") ctx.contentResolver.delete(u, null, null)
            else u.path?.let { File(it).delete() }
        }
} catch (e: Throwable) { Robustness.log("Downloads.deleteRef", e); throw e }
    }
}
