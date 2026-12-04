package de.myocd.gomusic

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.provider.MediaStore

/**
 * 26.11.101：资料库数据层（取代电台页）。
 *
 * 扫描**整台设备**的音频：系统媒体库里的全部音频 + App 下载目录里所有已下载的
 * 歌曲（下载走 MediaStore.Downloads，未必都进得去 Audio.Media，所以两路都收），
 * 按 Uri 去重。每首歌优先读「文件自身的内置元信息」：
 *  - 我们写进 FLAC VORBIS_COMMENT / PICTURE、MP3 ID3v2.4 的
 *    TITLE / ARTIST / ALBUM / 封面 / 网易云 id（[SongTags.read]）
 *  - 其余容器由系统 [MediaMetadataRetriever]（[LocalAudio.songOf]）读标准标签
 *  - 两者都没有时退回 MediaStore 的 TITLE / ARTIST / ALBUM 列
 *
 * 歌手或专辑为空的，统一归到「未知」，由 UI 分组时兜底。
 * ssid 沿用设备音频的 `dev:` 前缀，因此播放器、歌词链路都能直接复用，
 * 并且同步网易云云端歌单时会被明确排除（这部分歌曲不上传）。
 */
object LocalLibrary {

    const val UNKNOWN = "未知"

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

    fun scan(ctx: Context): List<Song> {
        val out = LinkedHashMap<String, Song>()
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
                MediaStore.Audio.Media.DURATION,
            )
            ctx.contentResolver.query(
                collection, projection, null, null,
                "${MediaStore.Audio.Media.DATE_ADDED} DESC",
            )?.use { c ->
                val ixId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val ixTitle = c.getColumnIndex(MediaStore.Audio.Media.TITLE)
                val ixArtist = c.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                val ixAlbum = c.getColumnIndex(MediaStore.Audio.Media.ALBUM)
                while (c.moveToNext()) {
                    val id = c.getLong(ixId)
                    val uri = ContentUris.withAppendedId(collection, id)
                    val fallback = Triple(
                        if (ixTitle >= 0) c.getString(ixTitle).orEmpty() else "",
                        if (ixArtist >= 0) c.getString(ixArtist).orEmpty() else "",
                        if (ixAlbum >= 0) c.getString(ixAlbum).orEmpty() else "",
                    )
                    val song = songOf(ctx, uri, fallback) ?: continue
                    out.putIfAbsent(song.audioUri.orEmpty(), song)
                }
            }
        }
        // ② 已下载歌曲（含 FLAC 单文件，元信息最全）
        runCatching {
            Prefs(ctx).downloads.forEach { rec ->
                if (rec.audio.isBlank()) return@forEach
                val uri = runCatching { android.net.Uri.parse(rec.audio) }.getOrNull()
                    ?: return@forEach
                val fallback = Triple(rec.title, rec.artist, rec.album)
                val song = songOf(ctx, uri, fallback) ?: return@forEach
                out.putIfAbsent(song.audioUri.orEmpty(), song)
            }
        }
        return out.values.toList()
    }

    /** 单首歌：文件内置标签 → 系统解析 → MediaStore 兜底 */
    private fun songOf(ctx: Context, uri: android.net.Uri, fallback: Triple<String, String, String>): Song? {
        val base = runCatching { LocalAudio.songOf(ctx, uri) }.getOrNull()
        val ref = uri.toString()
        val tag = runCatching { SongTags.read(ctx, ref) }.getOrNull()
        val ssid = base?.ssid ?: ("dev:" + ref.hashCode().toUInt().toString(16))
        val title = firstNonBlank(tag?.title, base?.title, fallback.first, uri.lastPathSegment)
        val artist = key(firstNonBlank(tag?.artist, base?.artist, fallback.second, ""))
        val album = key(firstNonBlank(tag?.album, base?.album, fallback.third, ""))
        if (title.isBlank() && artist == UNKNOWN && album == UNKNOWN) return null
        // 封面：优先 FLAC PICTURE / ID3 APIC，落到 App 私有缓存（不是交付文件）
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

    private fun fallbackCover(ctx: Context, uri: android.net.Uri, ssid: String): String? {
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
}
