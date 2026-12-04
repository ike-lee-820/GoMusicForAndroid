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
 * 26.12.2：资料库数据层。
 *
 * 四路汇总，按「文件名 + 字节数」去重：
 *  ① 系统媒体库全部音频（MediaStore.Audio.Media）
 *  ② App 下载目录里的全部已下载歌曲
 *  ③ 用户在资料库页手动导入的音频（SAF Uri，持久化授权后存入 Prefs）
 *  ④ 公共目录（Music / Download / Documents / Podcasts / Ringtones）递归找音频文件，
 *     只依赖系统媒体库会漏掉没被 MediaScanner 索引的文件 —— 26.12.2 补上这一路。
 *
 * 每首歌优先读文件内置标签（SongTags.read → LocalAudio.songOf → MediaStore 兜底），
 * 空元信息归「未知」。ssid 沿用 `dev:` 前缀，播放器/歌词链路直接复用，
 * 且明确不参与云端歌单上传。
 */
object LocalLibrary {

    const val UNKNOWN = "未知"

    private val AUDIO_EXT = setOf(
        "mp3", "flac", "ape", "wav", "m4a", "aac", "ogg", "oga", "opus",
        "wma", "aiff", "aif", "dsf", "dff", "m4b", "amr", "mp4", "3gp",
    )
    private val MAX_SCAN_FILES = 6000
    private val MAX_SCAN_DEPTH = 6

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

        fun add(uri: Uri, fallback: Triple<String, String, String>, hint: String? = null, size: Long = 0L) {
            val song = songOf(ctx, uri, fallback) ?: return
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
                while (c.moveToNext()) {
                    val id = c.getLong(ixId)
                    val uri = ContentUris.withAppendedId(collection, id)
                    val name = if (ixName >= 0) c.getString(ixName).orEmpty() else ""
                    val size = if (ixSize >= 0) c.getLong(ixSize) else 0L
                    if (name.isNotBlank() && !isAudioName(name)) continue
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
                add(uri, Triple(name.substringBeforeLast('.'), "", ""), name)
            }
        }

        // ④ 公共目录递归找音频（补上未被 MediaStore 索引的文件）
        runCatching {
            val roots = listOf(
                Environment.DIRECTORY_MUSIC,
                Environment.DIRECTORY_DOWNLOADS,
                Environment.DIRECTORY_DOCUMENTS,
                Environment.DIRECTORY_PODCASTS,
                Environment.DIRECTORY_RINGTONES,
                Environment.DIRECTORY_ALARMS,
            ).mapNotNull { d -> runCatching {
                Environment.getExternalStoragePublicDirectory(d)
            }.getOrNull() }
                .filter { it.exists() && it.isDirectory }
            var count = 0
            for (root in roots) {
                val it = root.walkTopDown().maxDepth(MAX_SCAN_DEPTH).iterator()
                while (it.hasNext() && count < MAX_SCAN_FILES) {
                    val f = it.next()
                    if (!f.isFile || !isAudioName(f.name)) continue
                    count++
                    add(Uri.fromFile(f), Triple(f.name.substringBeforeLast('.'), "", ""),
                        f.name, f.length())
                }
            }
            // App 私有外部目录（下载封面/音频也在这里）
            runCatching {
                ctx.getExternalFilesDir(null)?.let { root ->
                    root.walkTopDown().maxDepth(4).filter { it.isFile && isAudioName(it.name) }
                        .take(1000).forEach { f ->
                            add(Uri.fromFile(f),
                                Triple(f.name.substringBeforeLast('.'), "", ""), f.name, f.length())
                        }
                }
            }
        }
        return out.values.toList()
    }

    private fun isAudioName(n: String): Boolean {
        val d = n.lastIndexOf('.')
        return d >= 0 && d < n.lastIndex && n.substring(d + 1).lowercase() in AUDIO_EXT
    }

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

    /** 单首歌：文件内置标签 → 系统解析 → MediaStore 兜底 */
    private fun songOf(ctx: Context, uri: Uri, fallback: Triple<String, String, String>): Song? {
        val base = runCatching { LocalAudio.songOf(ctx, uri) }.getOrNull()
        val ref = uri.toString()
        val tag = runCatching { SongTags.read(ctx, ref) }.getOrNull()
        val ssid = base?.ssid ?: ("dev:" + ref.hashCode().toUInt().toString(16))
        val title = firstNonBlank(tag?.title, base?.title, fallback.first, uri.lastPathSegment)
        val artist = key(firstNonBlank(tag?.artist, base?.artist, fallback.second, ""))
        val album = key(firstNonBlank(tag?.album, base?.album, fallback.third, ""))
        if (title.isBlank() && artist == UNKNOWN && album == UNKNOWN) return null
        val cover = tag?.let { t ->
            t.cover?.let { bytes -> SongTags.ensureCover(ctx, ssid, bytes, t.coverMime) }
        } ?: base?.coverUrl ?: fallbackCover(ctx, uri, ssid)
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
    private const val CACHE_FILE = "library_cache_v1.json"

    private fun cacheFile(ctx: Context): File = File(ctx.filesDir, CACHE_FILE)

    /** 启动时读缓存立刻出列表；返回 null 表示还没有缓存，需要全量扫描 */
    fun readCache(ctx: Context): List<Song>? = runCatching {
        val f = cacheFile(ctx)
        if (!f.isFile) null
        else Http.json.decodeFromString<List<Song>>(f.readText()).takeIf { it.isNotEmpty() }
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
    ): Song? = runCatching { songOf(ctx, uri, fallback) }.getOrNull()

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
