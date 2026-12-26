package de.myocd.gomusic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File

/**
 * 录制任务的最小可恢复快照。
 *
 * RecorderJobHolder.pending 是内存单例，服务被系统回收后用 START_STICKY 重启时
 * intent 为 null、pending 也没了，旧版直接 stopSelf，任务就「无法继续」。
 * 这里只存可序列化的配置与歌曲标识；音频、歌词、封面在恢复后重新准备，
 * 不把 Bitmap / Typeface 这类大对象写进文件。
 */
@Serializable
data class RecJobSpec(
    val cfg: RecorderConfig,
    val ssid: String,
    val title: String,
    val artist: String,
    val album: String,
    val coverUrl: String?,
    val repoName: String?,
    val owner: String?,
    val source: String,
    val nmId: Long,
    val nmAlbumId: Long,
    val nmArtistId: Long,
    val mvId: Long,
    val durationMs: Long,
    val actualQuality: String,
    val coverPath: String = "",
    /** 26.12.56：六轨歌词原文落盘路径，恢复后重建逐字歌词 */
    val lyricPath: String = "",
)

object RecorderJobStore {
    private const val NAME = "rec_resume.json"
    private const val TRACKS = "rec_lyric_tracks.json"
    private val json = Http.json

    /** 26.12.56：六轨原文单独落盘（不塞进任务快照，避免 JSON 转义大段歌词） */
    fun saveTracks(ctx: Context, t: RecorderFlow.LyricTracks) {
        runCatching {
            File(ctx.filesDir, TRACKS).writeText(json.encodeToString(t))
        }
    }

    private fun loadTracks(ctx: Context): RecorderFlow.LyricTracks? = runCatching {
        val f = File(ctx.filesDir, TRACKS)
        if (f.exists()) json.decodeFromString<RecorderFlow.LyricTracks>(f.readText()) else null
    }.getOrNull()

    private fun tracksField(ctx: Context, spec: RecJobSpec): RecorderFlow.LyricTracks? =
        loadTracks(ctx) ?: runCatching {
            if (spec.lyricPath.isNotBlank())
                json.decodeFromString<RecorderFlow.LyricTracks>(File(spec.lyricPath).readText())
            else null
        }.getOrNull()

    fun save(ctx: Context, job: RecJob) {
        // 26.12.56：预览里已经构造好的逐字模型，先把六轨原文存下来
        runCatching {
            job.tracks?.let { saveTracks(ctx, it) }
        }
        runCatching {
            val s = job.song
            val bmp = job.cover
            val coverPath = if (bmp != null) {
                val f = File(ctx.filesDir, "rec_cover.png")
                f.outputStream().use { o -> bmp.compress(Bitmap.CompressFormat.PNG, 100, o) }
                f.absolutePath
            } else ""
            val spec = RecJobSpec(
                cfg = job.cfg,
                ssid = s.ssid, title = s.title, artist = s.artist, album = s.album,
                coverUrl = s.coverUrl, repoName = s.repoName, owner = s.owner,
                source = s.source, nmId = s.nmId, nmAlbumId = s.nmAlbumId,
                nmArtistId = s.nmArtistId, mvId = s.mvId,
                durationMs = job.durationMs, actualQuality = job.actualQuality,
                coverPath = coverPath,
                lyricPath = File(ctx.filesDir, TRACKS).absolutePath,
            )
            File(ctx.filesDir, NAME).writeText(json.encodeToString(spec))
        }
    }

    fun restore(ctx: Context): RecJob? = runCatching {
        val f = File(ctx.filesDir, NAME)
        if (f.exists()) {
            val spec = json.decodeFromString<RecJobSpec>(f.readText())
            val song = Song(
                ssid = spec.ssid, title = spec.title, artist = spec.artist,
                album = spec.album, coverUrl = spec.coverUrl,
                repoName = spec.repoName, owner = spec.owner, source = spec.source,
                nmId = spec.nmId, nmAlbumId = spec.nmAlbumId,
                nmArtistId = spec.nmArtistId, mvId = spec.mvId,
            )
            val cover = if (spec.coverPath.isNotBlank())
                runCatching { BitmapFactory.decodeFile(spec.coverPath) }.getOrNull() else null
            val tf = runCatching { RecorderFlow.recTypeface(ctx, spec.cfg) }
                .getOrDefault(Typeface.DEFAULT)
            val infoTf = runCatching { RecorderFlow.recInfoTypeface(ctx, spec.cfg) }
                .getOrDefault(Typeface.DEFAULT)
            val tracks = tracksField(ctx, spec)
            RecJob(
                cfg = spec.cfg,
                song = song,
                audioFile = File(ctx.cacheDir, "rec_resume_${System.currentTimeMillis()}.bin"),
                rows = emptyList(),
                word = tracks?.let { RecorderFlow.buildWordLyric(it) },
                cover = cover,
                typeface = tf,
                infoTypeface = infoTf,
                durationMs = spec.durationMs,
                actualQuality = spec.actualQuality,
            )
        } else null
    }.getOrNull()

    fun clear(ctx: Context) {
        runCatching { File(ctx.filesDir, NAME).delete() }
        runCatching { File(ctx.filesDir, "rec_cover.png").delete() }
        runCatching { File(ctx.filesDir, TRACKS).delete() }
    }
}
