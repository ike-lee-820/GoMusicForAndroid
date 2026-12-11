package de.myocd.gomusic

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 26.12.32：启动时对候选线路并发测速，最先完成的那条作为本次会话的 API 基址。
 * 26.12.33：按用户要求只保留两条 ——
 *   ① music.proxy.iobit.de5.net  ② mapi.myocd.de5.net（测速完成前的默认线路）
 *
 * 「完成」的定义：在 7.5 秒内拿到任意 HTTP 响应（2xx~4xx 都算服务端活着），
 * 超时 / 连接失败不算。测速是纯竞速，不阻塞启动，也不改任何在途请求：
 * [base] 是函数，每次拼 URL 时才读，切换后**新**请求立刻走新线路。
 */
object RouteManager {

    val ROUTES: List<String> = listOf(
        "https://music.proxy.iobit.de5.net",
        "https://mapi.myocd.de5.net",
    )

    /**
     * 测速完成前固定使用线路② —— 原项目一直用的就是 mapi，
     * 原来的兜底线路已移除，不能继续拿它当默认值。
     */
    const val FALLBACK_INDEX = 1

    @Volatile private var chosen: Int = FALLBACK_INDEX
    @Volatile private var manual: Int = FALLBACK_INDEX
    @Volatile var auto: Boolean = true
        private set

    /** 每条线路最近一次测速耗时（ms），-1 = 超时 / 失败 / 未测 */
    @Volatile var lastMs: LongArray = LongArray(ROUTES.size) { -1L }
        private set

    @Volatile var probing: Boolean = false
        private set

    @Volatile var winnerIndex: Int = -1
        private set

    private val busy = AtomicBoolean(false)

    fun currentIndex(): Int = if (auto) chosen else manual

    fun base(): String = ROUTES[currentIndex()]

    fun host(): String = base()
        .removePrefix("https://").removePrefix("http://").trimEnd('/')

    fun init(ctx: Context) {
try {
        val p = Prefs(ctx)
        auto = p.routeAuto
        manual = p.routeManual.coerceIn(0, ROUTES.lastIndex)
        // 每次启动都从线路②开始，测速结果出来再换，绝不留上一次的慢线路
        chosen = FALLBACK_INDEX
        winnerIndex = -1
} catch (e: Throwable) { Robustness.log("RouteManager.init", e); throw e }
    }

    fun setAuto(ctx: Context, on: Boolean) {
try {
        auto = on
        Prefs(ctx).routeAuto = on
        if (on) chosen = FALLBACK_INDEX
} catch (e: Throwable) { Robustness.log("RouteManager.setAuto", e); throw e }
    }

    /** 手动指定线路：同时关闭自动选择，符合「关闭自动选择并手动指定」 */
    fun setManual(ctx: Context, i: Int) {
try {
        manual = i.coerceIn(0, ROUTES.lastIndex)
        auto = false
        val p = Prefs(ctx)
        p.routeManual = manual
        p.routeAuto = false
        winnerIndex = manual
} catch (e: Throwable) { Robustness.log("RouteManager.setManual", e); throw e }
    }

    /** 独立短超时客户端：测速本身不能拖慢启动，也不抢播放连接池 */
    private val probeClient by lazy {
        Http.client.newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .callTimeout(7, TimeUnit.SECONDS)
            .build()
    }

    private data class Probe(val index: Int, val ms: Long, val ok: Boolean, val code: Int)

    private fun measure(index: Int, baseUrl: String): Probe {
try {
        val t0 = System.currentTimeMillis()
        return try {
            // /lyric 是所有网易云 API 兼容部署都有的免登录轻量接口
            val req = Request.Builder().url("$baseUrl/lyric?id=0").build()
            probeClient.newCall(req).execute().use { r ->
                // 必须把 body 读完，才算一次完整的往返
                runCatching { r.body?.string() }
                Probe(index, System.currentTimeMillis() - t0,
                    r.code in 200..499, r.code)
            }
        } catch (e: Exception) {
            Probe(index, System.currentTimeMillis() - t0, false, 0)
        }
} catch (e: Throwable) { Robustness.log("RouteManager.measure", e); throw e }
    }

    /**
     * 启动时竞速：第一个拿到 HTTP 响应的线路立刻生效。
     * 剩余线路的结果在后台继续收完，供设置页「测试线路」展示。
     */
    suspend fun probe(): Int {
        if (!busy.compareAndSet(false, true)) return currentIndex()
        probing = true
        val ms = LongArray(ROUTES.size) { -1L }
        val first = CompletableDeferred<Int>()
        // 独立 scope：coroutineScope 会等所有子协程结束才返回，
        // 那样「最先完成」的语义就没了（要等最慢那条跑完）。
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        return try {
            val jobs = ROUTES.mapIndexed { i, b ->
                scope.async(Dispatchers.IO) {
                    val r = measure(i, b)
                    synchronized(ms) { if (r.ok) ms[i] = r.ms }
                    if (r.ok && !first.isCompleted) first.complete(i)
                    r
                }
            }
            val w = withTimeoutOrNull(7_500L) { first.await() } ?: FALLBACK_INDEX
            if (auto) chosen = w
            winnerIndex = w
            NmLog.note("线路测速完成：${ROUTES[w]}（${ms[w]}ms），自动选择=$auto")
            // 后台收尾，不阻塞调用方
            scope.launch {
                // await 是 suspend，必须直接在 launch 的 suspend 块里调用；
                // forEach 的 lambda 不是 suspend，这里改用 for 循环
                for (d in jobs) {
                    try { d.await() } catch (e: Exception) { }
                }
                lastMs = ms
                probing = false
                busy.set(false)
            }
            w
        } catch (e: Exception) {
            lastMs = ms
            probing = false
            busy.set(false)
            FALLBACK_INDEX
        }
    }

    /** 设置页「测试线路」：等两条全部跑完，返回每条耗时 */
    suspend fun testAll(): LongArray = coroutineScope {
        if (!busy.compareAndSet(false, true)) return@coroutineScope lastMs
        probing = true
        try {
            val ms = LongArray(ROUTES.size) { -1L }
            val jobs = ROUTES.mapIndexed { i, b ->
                async(Dispatchers.IO) { measure(i, b) }
            }
            // await 是 suspend，forEachIndexed 的 lambda 不是 suspend
            for ((i, d) in jobs.withIndex()) {
                val r = try { d.await() } catch (e: Exception) { null }
                ms[i] = if (r?.ok == true) r.ms else -1L
            }
            lastMs = ms
            NmLog.note("线路手动测试：" + ROUTES.indices.joinToString(" / ") {
                "${it + 1}=${if (ms[it] >= 0) "${ms[it]}ms" else "失败"}"
            })
            ms
        } finally {
            probing = false
            busy.set(false)
        }
    }
}
