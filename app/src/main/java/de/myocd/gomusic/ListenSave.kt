package de.myocd.gomusic

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * 26.12.39：「边听边缓存」= 播放时把**整首当前 + 整首下一首**另存为
 * `Download/GoMusic/音乐/` 里的单文件，元信息（封面 / 歌词 / 歌名…）内嵌，
 * 并登记进下载记录。
 *
 * 与播放内部的 [PlayCache] / [PreCache] 不是一回事：
 *  - 那两个是 `cacheDir` 下的 SimpleCache，只用于播放加速，会被「清除缓存」清掉；
 *  - 这里产出的是用户可见的正式文件，不在 cacheDir，只有「清空下载」才会删。
 *
 * 零额外带宽：[PreCache] 把整首读进 SimpleCache 时已顺手把同一份完整字节
 * 写到 [PlayCache.rawCacheFile]；这里直接把它交给 [LocalLib.download] 打标签
 * 落盘，不重新下一次。中间产物没准备好时才回退网络（仍用已知直链，
 * 不再发取地址请求）。
 *
 * 静默：不进下载任务队列、不弹通知、不吐 toast；当前首 → 下一首严格串行。
 */
object ListenSave {

    /**
     * 26.12.44：让播放器先起播、PreCache（6s 让路）先补完整首，再写文件。
     * 以前 3s 就开始，播放缓存还没整首完成时 ListenSave 会自己重新下
     * 一遍整首 —— 既抢播放带宽，又让人觉得「歌没缓存完就播不了」。
     */
    private const val START_DELAY_MS = 8_000L
    /** 等播放缓存整首产物最多 20 秒，期间不发出任何音频请求 */
    private const val RAW_WAIT_MS = 20_000L
    private const val RAW_POLL_MS = 500L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var job: Job? = null
    @Volatile private var lastKey: String = ""

    /** 同一轮里同一首歌只处理一次 */
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    /**
     * 播放队列变化 / 起播时调用。
     *
     * [snapshot] 是调用瞬间的曲库快照（避免 IO 线程读 Compose state）；
     * [onSaved] 在 IO 线程回调，调用方自行切主线程更新下载记录。
     */
    fun onQueue(
        ctx: Context,
        curSsid: String,
        nextSsid: String,
        quality: String,
        level: String?,
        snapshot: List<Song>,
        onSaved: (DownloadRecord) -> Unit,
    ) {
        if (!Prefs(ctx).listenCache) {
            cancel()
            return
        }
        val key = "$curSsid|$nextSsid|$quality|${level.orEmpty()}"
        if (key == lastKey && job?.isActive == true) return
        lastKey = key
        job?.cancel()
        val app = ctx.applicationContext
        job = scope.launch {
            try {
                delay(START_DELAY_MS)
                if (!isActive) return@launch
                val targets = listOf(curSsid, nextSsid)
                    .distinct().filter { it.isNotBlank() }
                for (ssid in targets) {
                    if (!isActive) break
                    saveOne(app, ssid, quality, level, snapshot, onSaved)
                }
            } catch (e: Exception) {
                NmLog.note("边听边缓存调度结束：${e.message}")
            }
        }
    }

    private fun saveOne(
        ctx: Context,
        ssid: String,
        quality: String,
        level: String?,
        snapshot: List<Song>,
        onSaved: (DownloadRecord) -> Unit,
    ) {
        val p = Prefs(ctx)
        if (!p.listenCache) return

        // 网易云 / 插入歌曲以用户选定档位为准，其余用当前音质
        val want = if (
            (neteaseIdOf(ssid) != null || InsertLib.isInsert(ssid)) &&
            !level.isNullOrBlank()
        ) level else quality

        // 已经下载过这一档 → 不重复写文件
        if (p.downloads.any { it.ssid == ssid && (it.quality == want || it.quality == quality) }) return

        val song = snapshot.firstOrNull { it.ssid == ssid } ?: return
        // 设备本地 / 已下载的音源本来就在本地，不需要再另存一份
        val au = song.audioUri
        if (!au.isNullOrBlank()) {
            val sch = Uri.parse(au).scheme
            if (sch == null || sch.equals("file", true) || sch.equals("content", true)) return
        }

        val mark = "$ssid|$want"
        if (!inFlight.add(mark)) return
        try {
            val url = resolveUrl(ssid, quality, level) ?: run {
                NmLog.note("边听边缓存跳过 ${song.title}：暂无可用直链")
                return
            }
            val raw = waitRaw(ctx, url)
            if (raw == null) {
                NmLog.note("边听边缓存等待播放缓存完成：${song.title}（本轮不另下）")
                return
            }
            NmLog.note("边听边缓存：开始保存 ${song.title}（播放缓存导出）")
            val rec = LocalLib.download(
                ctx, song, want,
                urlOverride = url,
                audioSource = raw,
            )
            onSaved(rec)
            NmLog.note("边听边缓存：已保存 ${rec.title} → ${rec.audio}")
        } catch (e: Exception) {
            NmLog.note("边听边缓存失败 ${song.title}：${e.message}")
        } finally {
            inFlight.remove(mark)
        }
    }

    /**
     * 26.12.44：等 [PreCache] 把整首读进 SimpleCache 并导出完整 raw。
     * 只轮询本地文件，**绝不发网络请求** —— 播放链路自己会下完这首歌，
     * 这里再下一遍纯属抢带宽。超时就本轮跳过，下次 onQueue 再试。
     */
    private fun waitRaw(ctx: Context, url: String): java.io.File? {
try {
        val f = PlayCache.rawCacheFile(ctx, url)
        val deadline = System.currentTimeMillis() + RAW_WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            if (job?.isActive != true) return null   // 切歌 / 开关关闭
            if (f.isFile && f.length() > 0) return f
            Thread.sleep(RAW_POLL_MS)
        }
        return null
} catch (e: Throwable) { Robustness.log("ListenSave.waitRaw", e); throw e }
    }

    /** 只取已解析好的直链，绝不新发取地址请求去抢播放带宽 */
    private fun resolveUrl(ssid: String, quality: String, level: String?): String? {
try {
        PlayCache.resolvedUrl(ssid)?.takeIf { remote(it) }?.let { return it }
        if (InsertLib.isInsert(ssid)) {
            return InsertLib.playUrl(ssid, level?.takeIf { it.isNotBlank() } ?: quality)
                ?.takeIf { remote(it) }
        }
        val nid = neteaseIdOf(ssid) ?: return null
        if (!Netease.hasAudioUrl(nid, quality, level)) return null
        return runCatching { Netease.audioUrl(nid, quality, level) }
            .getOrNull()?.takeIf { remote(it) }
} catch (e: Throwable) { Robustness.log("ListenSave.resolveUrl", e); throw e }
    }

    private fun remote(u: String): Boolean {
try {
        val s = Uri.parse(u).scheme?.lowercase() ?: return false
        return s == "http" || s == "https"
} catch (e: Throwable) { Robustness.log("ListenSave.remote", e); throw e }
    }

    /** 开关关闭 / 切到离线 / 服务销毁时取消，不再写文件 */
    fun cancel() {
try {
        job?.cancel()
        job = null
        lastKey = ""
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("ListenSave.cancel", e) }
    }
}
