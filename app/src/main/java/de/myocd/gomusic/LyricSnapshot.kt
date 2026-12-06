package de.myocd.gomusic

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File

/**
 * 26.12.40：当前歌词的**持久快照**。
 *
 * 熄屏 / Doze / 系统回收 Activity 或整个进程后，[MainViewModel] 可能重建，
 * 而 MediaController 还没连上、网络还没验证完，此时歌词只在内存里就会白屏。
 * 这里把「当前歌曲 id + 归一化后的 LRC 文本 + 歌词页开关」落一份到 filesDir
 * （不是 cacheDir，「清除缓存」清不掉），VM init 先读它立刻恢复行级歌词，
 * 再由 attach → onItem 后台补回逐字时间轴 / 罗马音。
 *
 * 只存 LRC 文本，不存 [WordLyric] 对象：恢复时 WordLyricParser.parse(lrc=...)
 * 会退化成「整行一个字组」，高亮与滚动照常工作，等加载完自动换成完整逐字模型。
 */
@Serializable
data class LyricSnap(
    val ssid: String = "",
    val lrc: String = "",
    val time: Long = 0L,
    val showLyrics: Boolean = false,
    val showLyricsSheet: Boolean = false,
    /** 26.12.40：播放页是否展开、当前是哪个分页（封面 / 歌词 / 队列） */
    val showPlayer: Boolean = false,
    val playerPage: Int = 0,
)

object LyricSnapshot {
    private const val FILE = "lyric_snapshot.json"
    /** 超过这个时间就只恢复歌词文本，不再自动弹回歌词页 */
    private const val UI_TTL_MS = 30 * 60 * 1000L

    private fun file(ctx: Context): File = File(ctx.applicationContext.filesDir, FILE)

    /** 同步读：文件只有几 KB，VM init 要立刻出词，不能等协程 */
    fun read(ctx: Context): LyricSnap? = runCatching {
        val f = file(ctx)
        if (!f.isFile) return null
        val s = Http.json.decodeFromString<LyricSnap>(f.readText())
        s.takeIf { it.ssid.isNotBlank() && it.lrc.isNotBlank() }
    }.getOrNull()

    /** 歌词文本落盘（切歌时写一次）。lrc 允许为空：切到无歌词的歌要把旧快照作废 */
    fun writeLyrics(ctx: Context, ssid: String, lrc: String) {
        if (ssid.isBlank()) return
        runCatching {
            val old = read(ctx) ?: LyricSnap()
            write(ctx, old.copy(ssid = ssid, lrc = lrc, time = System.currentTimeMillis()))
        }
    }

    /** 熄屏 / 退到后台时记下歌词页与播放页开关 */
    fun writeUi(
        ctx: Context,
        showLyrics: Boolean,
        showLyricsSheet: Boolean,
        showPlayer: Boolean,
        playerPage: Int,
    ) {
        runCatching {
            val old = read(ctx) ?: return
            write(ctx, old.copy(
                showLyrics = showLyrics,
                showLyricsSheet = showLyricsSheet,
                showPlayer = showPlayer,
                playerPage = playerPage,
            ))
        }
    }

    private fun write(ctx: Context, s: LyricSnap) {
        val f = file(ctx)
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(Http.json.encodeToString(s))
        if (!tmp.renameTo(f)) {
            f.writeText(tmp.readText())
            tmp.delete()
        }
    }

    /** 新鲜快照才恢复页面开关，避免隔天打开 App 突然弹出歌词页 */
    fun uiFresh(s: LyricSnap): Boolean =
        System.currentTimeMillis() - s.time in 0..UI_TTL_MS
}
