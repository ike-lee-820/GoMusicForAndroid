package de.myocd.gomusic

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import kotlinx.serialization.encodeToString

/**
 * 26.12.22：资料库数据层 —— **完全扫描所有文件**。
 *
 * 四路汇总，按「文件名 + 字节数」去重：
 *  ① 系统媒体库全部音频（MediaStore.Audio.Media，需要 READ_MEDIA_AUDIO / READ_EXTERNAL_STORAGE）
 *  ② App 下载目录里的全部已下载歌曲
 *  ③ 用户在资料库页手动导入的音频（SAF Uri，持久化授权后存入 Prefs）
 *  ④ **全盘递归**：从 /storage/emulated/0、/storage 下每一个卷（外置 SD 卡）、
 *     App 私有内外目录出发，遍历所有子目录，不再限定「6 个公共目录 / 6 层 / 6000 文件」。
 *     拿到「所有文件访问权限」后 File API 能直接读到未被 MediaScanner 索引的文件。
 *
 * 格式：MP3 / WMA / WAV / APE / FLAC / OGG / AAC 全部识别（另含 m4a / opus /
 * aiff / dsf / wv / tta 等常见容器）。26.12.39：扩展名判定统一到 [AudioTypes]，
 * mp4 / 3gp / mkv / avi 等视频容器不再被当成音频扫进来。每首歌优先读文件内置标签
 * （SongTags.read → LocalAudio.songOf → 直接路径 MediaMetadataRetriever → 文件名），
 * 空元信息归「未知」。ssid 沿用 `dev:` 前缀，且明确不参与云端歌单上传。
 */
object LocalLibrary {

    const val UNKNOWN = "未知"

    /** 只防病态目录（软链环 / 百万级文件），正常设备远达不到，不截断音频数量 */
    private const val MAX_WALK_ENTRIES = 400_000
    private const val MAX_WALK_DEPTH = 64

    /** 归一化分组键：空 / 未知 / <unknown> 一律并到「未知」 */
    fun key(v: String?): String {
        val t = v?.trim().orEmpty()
        if (t.isEmpty()) return UNKNOWN
        val low = t.lowercase()
        if (low == "unknown" || low == "<unknown>" || low == "null" ||
            low == "未知" || low == "未知歌手" || low == "未知专辑" ||
            low == "unknown artist" || low == "unknown album"
        ) return UNKNOWN
        return t
    }

    /**
     * 26.12.9：全量扫描。hidden 里是用户从资料库移除的 audioUri，
     * 手动刷新 / 启动重扫后也不会再把它们加回来。
     */
    fun scan(ctx: Context, hidden: Set<String> = emptySet()): List<Song> {
        val out = LinkedHashMap<String, Song>()
        val seen = HashSet<String>()

        fun add(
            uri: Uri, fallback: Triple<String, String, String>,
            hint: String? = null, size: Long = 0L, file: File? = null,
        ) {
            // 26.12.39：四路汇总的统一闸门。视频容器即使被 MediaStore 误索引、
            // 或被用户从文件选择器选中，也不会进资料库。
            if (AudioTypes.isVideoRef(uri.toString(), hint)) return
            val song = songOf(ctx, uri, fallback, file) ?: return
            if (song.audioUri.orEmpty() in hidden) return
            val k = dedupKey(ctx, uri, hint, size, song)
            if (!seen.add(k)) return
            out[song.audioUri.orEmpty()] = song
        }

        // ① 系统媒体库全部音频
        runCatching {
            val collection = if (Build.VERSION.SDK_INT >= 29)
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.MIME_TYPE,
            )
            ctx.contentResolver.query(
                collection, projection, null, null,
                "${MediaStore.Audio.Media.DATE_ADDED} DESC",
            )?.use { c ->
                val ixId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val ixTitle = c.getColumnIndex(MediaStore.Audio.Media.TITLE)
                val ixArtist = c.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                val ixAlbum = c.getColumnIndex(MediaStore.Audio.Media.ALBUM)
                val ixName = c.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val ixSize = c.getColumnIndex(MediaStore.Audio.Media.SIZE)
                val ixMime = c.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE)
                while (c.moveToNext()) {
                    val id = c.getLong(ixId)
                    val uri = ContentUris.withAppendedId(collection, id)
                    val name = if (ixName >= 0) c.getString(ixName).orEmpty() else ""
                    val size = if (ixSize >= 0) c.getLong(ixSize) else 0L
                    val mime = if (ixMime >= 0) c.getString(ixMime).orEmpty() else ""
                    // 26.12.39：部分 ROM 会把 mp4 视频索引进 Audio.Media。
                    // MIME 明确是 video/ 直接跳过；显示名（或文件扩展名）
                    // 不是音频白名单的也跳过，没有显示名时才交给后面的闸门。
                    if (mime.startsWith("video/", true)) continue
                    // 有扩展名才按白名单判；部分 ROM 的 DISPLAY_NAME 不带扩展名，
                    // 这时交给 MIME + 下面的统一闸门，别把正常音频误删。
                    if (name.isNotBlank() && AudioTypes.hasExt(name) &&
                        !AudioTypes.isAudioName(name)) continue
                    add(
                        uri,
                        Triple(
                            if (ixTitle >= 0) c.getString(ixTitle).orEmpty() else "",
                            if (ixArtist >= 0) c.getString(ixArtist).orEmpty() else "",
                            if (ixAlbum >= 0) c.getString(ixAlbum).orEmpty() else "",
                        ),
                        name, size,
                    )
                }
            }
        }

        // ② 已下载歌曲（含 FLAC 单文件，元信息最全）
        runCatching {
            Prefs(ctx).downloads.forEach { rec ->
                if (rec.audio.isBlank()) return@forEach
                val uri = runCatching { Uri.parse(rec.audio) }.getOrNull() ?: return@forEach
                val f = runCatching { File(uri.path.orEmpty()) }.getOrNull()
                add(uri, Triple(rec.title, rec.artist, rec.album),
                    f?.name ?: rec.title, f?.length() ?: 0L)
            }
        }

        // ③ 用户手动导入的音频（content Uri，已持久化读权限）
        runCatching {
            Prefs(ctx).libraryUris.forEach { raw ->
                val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return@forEach
                val name = runCatching {
                    ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (i >= 0 && c.moveToFirst()) c.getString(i) else null
                    }
                }.getOrNull().orEmpty()
                // 26.12.39：以前这里不过滤，用户选到视频 / 历史里存了视频 Uri
                // 就会一直留在资料库。有显示名时按音频白名单，认不出的交给闸门。
                if (name.isNotBlank() && AudioTypes.hasExt(name) &&
                    !AudioTypes.isAudioName(name)) return@forEach
                add(uri, Triple(name.substringBeforeLast('.'), "", ""), name)
            }
        }

        // ④ 26.12.22：完全扫描所有文件 —— 所有存储卷的所有目录，无公共目录白名单
        runCatching {
            for (f in scanAllFiles(ctx)) {
                add(
                    Uri.fromFile(f),
                    Triple(f.name.substringBeforeLast('.'), "", ""),
                    f.name, f.length(), f,
                )
            }
        }

        return out.values.toList()
    }

    private fun isAudioName(n: String): Boolean = AudioTypes.isAudioName(n)

    /**
     * 26.12.22：所有可访问的存储根。/storage 下每一个卷都扫（外置 SD 卡通常是
     * /storage/XXXX-XXXX），不只扫 Environment.getExternalStoragePublicDirectory
     * 那 6 个固定目录。逐目录 try/catch，某一卷没权限不影响其它卷。
     */
    private fun scanRoots(ctx: Context): List<File> {
        val out = LinkedHashSet<File>()
        fun put(f: File?) {
            if (f == null) return
            runCatching { if (f.exists()) out.add(f.canonicalFile) }
        }
        put(Environment.getExternalStorageDirectory())
        put(File("/sdcard"))
        runCatching {
            File("/storage").listFiles()?.forEach { v ->
                if (v.isDirectory && v.name != "emulated" && v.name != "self") put(v)
            }
        }
        runCatching { ctx.getExternalFilesDirs(null)?.forEach { put(it) } }
        put(ctx.getExternalFilesDir(null))
        put(ctx.filesDir)
        put(ctx.cacheDir)
        return out.filter { it.isDirectory || isAudioName(it.name) }
    }

    /** 递归列出所有卷里的全部音频文件，无 6 层深度 / 6000 文件上限 */
    private fun scanAllFiles(ctx: Context): List<File> {
        val result = ArrayList<File>()
        val visited = HashSet<String>()
        var entries = 0
        fun walk(dir: File, depth: Int) {
            if (depth > MAX_WALK_DEPTH || entries > MAX_WALK_ENTRIES) return
            val key = runCatching { dir.canonicalPath }.getOrNull() ?: return
            if (!visited.add(key)) return
            val children = runCatching { dir.listFiles() }.getOrNull() ?: return
            for (f in children) {
                entries++
                if (entries > MAX_WALK_ENTRIES) return
                when {
                    f.isDirectory -> walk(f, depth + 1)
                    isAudioName(f.name) -> result.add(f)
                }
            }
        }
        for (root in scanRoots(ctx)) {
            if (root.isDirectory) walk(root, 0)
            else if (isAudioName(root.name)) result.add(root)
        }
        return result
    }

    /**
     * 直接路径读元信息：file:// Uri 在部分 ROM 上过不了 MediaMetadataRetriever，
     * WMA / APE / AAC / OGG 这些容器也常解不出内嵌标签。用 setDataSource(path)
     * 兜底，保证七种格式至少拿到标题 / 歌手 / 专辑 / 封面，实在没有再用文件名。
     */
    private data class FileMeta(
        val title: String, val artist: String, val album: String, val cover: ByteArray?,
    )

    private fun directMeta(f: File): FileMeta? = runCatching {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(f.absolutePath)
            val artist = r.extractMetadata(
                android.media.MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST,
            )?.takeIf { it.isNotBlank() && !it.equals("<unknown>", true) }
                ?: r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    .orEmpty()
            FileMeta(
                r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE)
                    .orEmpty(),
                artist,
                r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    .orEmpty(),
                r.embeddedPicture,
            )
        } finally {
            runCatching { r.release() }
        }
    }.getOrNull()

    /** content Uri 与 file Uri 指向同一文件时用「文件名 + 大小」并掉 */
    private fun dedupKey(
        ctx: Context, uri: Uri, hint: String?, size: Long, song: Song,
    ): String {
        val name = (hint?.takeIf { it.contains('.') } ?: uri.lastPathSegment
            ?: song.title).substringAfterLast('/').lowercase()
        val bytes = if (size > 0L) size else runCatching {
            when {
                uri.scheme == null || uri.scheme == "file" -> File(uri.path.orEmpty()).length()
                else -> ctx.contentResolver.query(
                    uri, arrayOf(OpenableColumns.SIZE), null, null, null,
                )?.use { c -> if (c.moveToFirst()) c.getLong(0) else 0L } ?: 0L
            }
        }.getOrDefault(0L)
        return "$name|$bytes"
    }

    /** 单首歌：文件内置标签 → 系统解析 → 直接路径元数据 → 文件名兜底 */
    private fun songOf(
        ctx: Context, uri: Uri, fallback: Triple<String, String, String>, file: File? = null,
    ): Song? {
        // 26.12.24：扫描上千首时不重复读容器歌词标签（播放时按需读一次并缓存）；
        // 且 ssid 必须与 LocalAudio 的稳定 id 一致，否则 devlyric 缓存永远对不上。
        val base = runCatching {
            LocalAudio.songOf(ctx, uri, file, withLyrics = false)
        }.getOrNull()
        val ref = uri.toString()
        val tag = runCatching { SongTags.read(ctx, ref) }.getOrNull()
        // 全盘扫描可能上千首，别对每首都再开一次 MediaMetadataRetriever：
        // 只有容器标签 / 系统解析都缺时才走直接路径兜底
        val direct = if (file != null && (base == null || tag == null)) directMeta(file) else null
        val ssid = base?.ssid ?: LocalAudio.stableSsid(uri)
        val title = firstNonBlank(
            tag?.title, base?.title, direct?.title, fallback.first, uri.lastPathSegment,
        )
        val artist = key(firstNonBlank(
            tag?.artist, base?.artist, direct?.artist, fallback.second, "",
        ))
        val album = key(firstNonBlank(
            tag?.album, base?.album, direct?.album, fallback.third, "",
        ))
        if (title.isBlank() && artist == UNKNOWN && album == UNKNOWN) return null
        val cover = tag?.let { t ->
            t.cover?.let { bytes -> SongTags.ensureCover(ctx, ssid, bytes, t.coverMime) }
        } ?: base?.coverUrl
            ?: direct?.cover?.let { bytes ->
                SongTags.ensureCover(ctx, ssid, bytes, SongTags.imageMime(bytes))
            }
            ?: fallbackCover(ctx, uri, ssid)
        return Song(
            ssid = ssid,
            title = title.ifBlank { UNKNOWN },
            artist = artist,
            album = album,
            coverUrl = cover,
            source = SRC_LOCAL,
            nmId = tag?.nmId?.takeIf { it > 0 } ?: base?.nmId ?: 0,
            audioUri = ref,
        )
    }

    private fun fallbackCover(ctx: Context, uri: Uri, ssid: String): String? {
        val r = android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, uri)
            val b = r.embeddedPicture ?: return null
            SongTags.ensureCover(ctx, ssid, b, SongTags.imageMime(b))
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    private fun firstNonBlank(vararg v: String?): String =
        v.firstOrNull { !it.isNullOrBlank() && !it.equals("<unknown>", true) }?.trim().orEmpty()

    // ---------------------------------------------------------------- 26.12.9 缓存
    /**
     * 26.12.39：升 v2 —— 26.12.9 起的 v1 缓存里可能存过视频条目。
     * 与 [readCache] 的过滤双保险：旧文件直接不读，启动全量扫描
     * （本来每次启动都会跑）重建一份干净的缓存，不留任何残留。
     */
    private const val CACHE_FILE = "library_cache_v2.json"

    private fun cacheFile(ctx: Context): File = File(ctx.filesDir, CACHE_FILE)

    /**
     * 启动时读缓存立刻出列表；返回 null 表示还没有缓存，需要全量扫描。
     * 26.12.39：旧版本缓存里可能已经存了视频条目，回读时先滤掉，
     * 不用等后台全量扫描写完就能看到干净的列表（扫描后还会再写回一次）。
     */
    fun readCache(ctx: Context): List<Song>? = runCatching {
        val f = cacheFile(ctx)
        if (!f.isFile) null
        else Http.json.decodeFromString<List<Song>>(f.readText())
            .filterNot { AudioTypes.isVideoRef(it.audioUri) }
            .takeIf { it.isNotEmpty() }
    }.getOrNull()

    /** 原子写：先写 .tmp 再 rename，避免写到一半被杀留下坏 JSON */
    fun writeCache(ctx: Context, list: List<Song>): Boolean = runCatching {
        val f = cacheFile(ctx)
        val tmp = File(f.absolutePath + ".tmp")
        tmp.writeText(Http.json.encodeToString(list))
        tmp.renameTo(f) || runCatching { f.writeText(tmp.readText()); tmp.delete(); true }.getOrDefault(false)
    }.getOrDefault(false)

    /** 下载完成 / 手动导入时插入单曲，走与全量扫描完全相同的文件标签解析 */
    fun songOfUri(
        ctx: Context, uri: Uri, fallback: Triple<String, String, String>,
    ): Song? {
        if (AudioTypes.isVideoRef(uri.toString())) return null
        return runCatching { songOf(ctx, uri, fallback) }.getOrNull()
    }

    /** 尽力删除本地音频文件（公共目录在 Android 11+ 可能无直接删除权限） */
    fun deleteAudioFile(ctx: Context, ref: String?): Boolean {
        if (ref.isNullOrBlank()) return false
        val uri = runCatching { Uri.parse(ref) }.getOrNull() ?: return false
        return runCatching {
            when {
                uri.scheme == null || uri.scheme == "file" ->
                    File(uri.path.orEmpty()).let { it.exists() && it.delete() }
                uri.scheme == "content" -> ctx.contentResolver.delete(uri, null, null) > 0
                else -> false
            }
        }.getOrDefault(false)
    }
}
