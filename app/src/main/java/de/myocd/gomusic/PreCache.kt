@file:OptIn(UnstableApi::class)
package de.myocd.gomusic

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 26.12.34：播放时**优先把整首歌 + 下一首歌缓存完**。
 *
 * 和已有的 [PlayCache]「边播边缓存」不是一回事：
 *  - 原来只缓存播放器读过的部分，播到哪儿存到哪儿，听一半切歌就只剩一半；
 *  - 这里在播放开始后主动把当前首**剩余部分**补完，再把下一首整首拉下来，
 *    切歌 / 回听 / 断网都能直接命中本地缓存，不用等网络重新解析。
 *
 * 关键做法：复用**同一个 SimpleCache** 和同一套 CacheDataSource。
 * CacheDataSource 读数据时，已缓存的段从本地读、缺口才走网络 ——
 * 所以当前首不会出现「播放器下一遍 + 预缓存再下一遍」的双倍带宽，
 * 播放器已经缓冲的前 20 秒会被直接跳过，只补尾部。
 *
 * 优先级严格串行：当前首 → 下一首，同一时刻只有 1 个音频流在跑，
 * 不会和播放解析、搜索、歌单同步抢带宽。切歌立即取消旧任务重新排队。
 */
object PreCache {

    /** UA / Referer 全部放在 upstream 默认头里，DataSpec 不需要带 headers */
    private val HTTP_HEADERS = mapOf(
        "Referer" to "https://music.163.com/",
        "User-Agent" to
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/123.0.0.0 Safari/537.36",
    )

    private const val BUF_SIZE = 256 * 1024
    /** 单首保护上限：超大母带也不至于把 cache 撑爆（LRU 仍会自行淘汰） */
    private const val MAX_PER_SONG = 800L * 1024 * 1024
    /** 已完成缓存的 10 分钟内不重复整首扫一遍本地缓存 */
    private const val DONE_TTL_MS = 10 * 60 * 1000L
    /** 让播放器先把起播缓冲填满，再开始补整首，避免抢起播带宽 */
    // 26.12.43：播放器多连接先灌满起播缓冲，预缓存稍后再补尾
    private const val START_DELAY_MS = 6_000L
    /** 26.12.51：等强同步收尾的最长时间，超时照常开始补整首 */
    private const val SYNC_WAIT_MS = 20_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val done = ConcurrentHashMap<String, Long>()

    @Volatile private var job: Job? = null
    @Volatile private var lastKey: String = ""

    /** 当前首与下一首的真实直链，切歌日志与 PlayCache 收敛都用它 */
    @Volatile var currentUrl: String? = null
        private set
    @Volatile var nextUrl: String? = null
        private set

    /**
     * 播放队列变化 / 开始播放时调用。
     *
     * [curSsid] 与 [nextSsid] 是 MediaItem 的 mediaId（即 ssid），
     * 已在播放的那首会命中 resolver 记下的真实直链，零额外 API 请求。
     */
    fun onQueue(
        ctx: Context,
        curSsid: String,
        nextSsid: String,
        quality: String,
        level: String?,
    ) {
        val key = "$curSsid|$nextSsid|$quality|${level.orEmpty()}"
        if (key == lastKey && job?.isActive == true) return
        lastKey = key
        job?.cancel()
        val app = ctx.applicationContext
        job = scope.launch {
            try {
                delay(START_DELAY_MS)
                if (!isActive) return@launch
                val p = Prefs(app)
                Netease.cookie = p.nmCookie
                InsertLib.ensure(app)

                val cur = resolve(app, curSsid, quality, level)
                val nxt = resolve(app, nextSsid, quality, level)
                currentUrl = cur
                nextUrl = nxt
                // 收敛 SimpleCache：只保留当前 + 下一首（外加播放器正在读的上一首）
                PlayCache.setKeep(setOfNotNull(cur, nxt))
                NmLog.note("预缓存排队：当前=${cur?.take(60) ?: "本地/无"} 下一首=${nxt?.take(60) ?: "无"}")

                // ① 优先补完当前整首
                if (cur != null && isActive) cacheWhole(app, cur, "当前")
                // ② 再整首缓存下一首
                if (nxt != null && nxt != cur && isActive) cacheWhole(app, nxt, "下一首")
            } catch (e: Exception) {
                NmLog.note("预缓存调度结束：${e.message}")
            }
        }
    }

    /** 停止播放 / 切到离线时取消，不占带宽 */
    fun cancel() {
try {
        job?.cancel()
        job = null
        lastKey = ""
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PreCache.cancel", e) }
    }

    /** 诊断：供开发者模式查看 */
    fun diagnostics(): String =
        "整首预缓存：当前=${currentUrl?.take(48) ?: "无"} / 下一首=${nextUrl?.take(48) ?: "无"} / 已完成=${done.size}"

    /**
     * ssid → 真实音源直链。
     * 顺序：resolver 记下的真实地址 → 插入曲库直链 → 网易云地址缓存（命中即零请求）。
     * 已下载 / 设备本地文件返回 null —— 本来就在本地，不需要再缓存一份。
     */
    private fun resolve(ctx: Context, ssid: String, quality: String, level: String?): String? {
try {
        if (ssid.isBlank()) return null
        val p = Prefs(ctx)
        val want = if (
            (neteaseIdOf(ssid) != null || InsertLib.isInsert(ssid)) &&
            !level.isNullOrBlank()
        ) level!! else quality

        runCatching { LocalLib.audioUri(ctx, ssid, want) }.getOrNull()?.let { return null }

        PlayCache.resolvedUrl(ssid)?.let { return it }

        if (InsertLib.isInsert(ssid)) {
            return InsertLib.playUrl(ssid, want)?.takeIf { remote(it) }
        }
        val nid = neteaseIdOf(ssid) ?: return null
        // 只取 Prefetcher / 播放解析已经放好的地址缓存，**不发任何取地址请求**：
        // 这条链路绝不能和正在解析的播放地址抢连接。下一首地址还没预取好
        // 就本轮跳过，切歌时 onQueue 会重跑，那时必然已命中。
        if (!Netease.hasAudioUrl(nid, quality, level)) return null
        val u = runCatching { Netease.audioUrl(nid, quality, level) }.getOrNull()
        return u?.takeIf { remote(it) }
} catch (e: Throwable) { Robustness.log("PreCache.resolve", e); throw e }
    }

    private fun remote(u: String): Boolean {
try {
        val s = Uri.parse(u).scheme?.lowercase() ?: return false
        return s == "http" || s == "https"
} catch (e: Throwable) { Robustness.log("PreCache.remote", e); throw e }
    }

    /**
     * 把一首歌完整写进 SimpleCache。
     *
     * 不依赖 media3 内部 CacheWriter：直接驱动 CacheDataSource 从 position 0
     * 一路读到 EOF，它自己负责「已缓存段读本地、缺口走网络并落盘」。
     * 与播放器用的是同一个 SimpleCache / 同一个默认 key 规则（uri.toString()），
     * 所以播放器后续打开这首歌会**直接命中**，不需要改播放链路。
     */
    private suspend fun waitForSync() {
        var waited = 0L
        while (SyncGate.syncing && job?.isActive == true && waited < SYNC_WAIT_MS) {
            delay(500L)
            waited += 500L
        }
        if (waited > 0L) NmLog.note("整首预缓存让路歌单同步 ${waited}ms")
    }

    private suspend fun cacheWhole(ctx: Context, url: String, tag: String): Boolean {
try {
        // 26.12.51：同步进行中先让路（在预缓存协程里挂起等待，不占线程），
        // 等同步跑完再继续补整首，任务本身不取消、优先级顺序不变。
        waitForSync()
        val now = System.currentTimeMillis()
        val last = done[url]
        val raw = PlayCache.rawCacheFile(ctx, url)
        // 26.12.39：只有「已缓存过」且中间产物还在才算命中；否则重读一遍
        // SimpleCache 把完整字节导出，供「边听边缓存」另存到下载目录。
        if (last != null && now - last < DONE_TTL_MS && raw.isFile && raw.length() > 0) return true

        val httpBase = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(HTTP_HEADERS)
            .setConnectTimeoutMs(8_000)
            .setReadTimeoutMs(8_000)
        // 26.12.43：整首预缓存也走同一套多连接分段，不再单连接慢慢补
        val http = ParallelHttpDataSource.Factory(
            httpBase, ctx.cacheDir,
            // 预缓存用一半连接数，别和正在起播的播放器抢满带宽
            { (Prefs(ctx).audioThreads / 2).coerceAtLeast(2) },
            HTTP_HEADERS,
        )
        val upstream = DefaultDataSource.Factory(ctx, http)
        val factory = CacheDataSource.Factory()
            .setCache(PlayCache.get(ctx))
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val ds = factory.createDataSource()
        val part = File(raw.parentFile, raw.name + ".part")
        val out = try { part.outputStream().buffered() } catch (e: Exception) { null }
        var complete = false
        var total = 0L
        val spec = DataSpec.Builder()
            .setUri(Uri.parse(url))
            .setPosition(0)
            .setLength(C.LENGTH_UNSET.toLong())
            .build()
        return try {
            // 26.12.45：记住源声明的总长，close() 后读到的 -1 不算整首完成，
            // 免得半首歌被 rename 成 raw 产物、播放时解码出错甚至崩溃
            val expected = ds.open(spec)
            val buf = ByteArray(BUF_SIZE)
            total = 0L
            val t0 = System.currentTimeMillis()
            while (true) {
                // 切歌会 cancel 掉 job；这里用 job 状态而不是 scope.isActive
                // （CoroutineScope 没有 isActive 属性）
                if (job?.isActive != true || total >= MAX_PER_SONG) break
                val n = ds.read(buf, 0, buf.size)
                if (n < 0) {
                    complete = expected == C.LENGTH_UNSET.toLong() || total >= expected
                    break
                }   // C.RESULT_END_OF_INPUT
                total += n
                // 26.12.39：同一份字节顺手写一份，边听边缓存直接复用
                out?.write(buf, 0, n)
            }
            val ms = System.currentTimeMillis() - t0
            if (total > 0) {
                done[url] = System.currentTimeMillis()
                NmLog.note("整首预缓存完成[$tag] ${total / 1024 / 1024}MB / ${ms}ms")
                true
            } else {
                false
            }
        } catch (e: Exception) {
            NmLog.note("整首预缓存跳过[$tag]：${e.message}")
            false
        } finally {
            runCatching { out?.close() }
            // 只有完整读到 EOF 才留下中间产物；中断 / 截断一律删掉，
            // 免得「边听边缓存」拿半首歌打出坏文件
            runCatching {
                if (complete && total > 0 && part.isFile) {
                    if (raw.exists()) raw.delete()
                    part.renameTo(raw)
                } else part.delete()
            }
            runCatching { ds.close() }
        }
} catch (e: Throwable) { Robustness.log("PreCache.cacheWhole", e); throw e }
    }
}
