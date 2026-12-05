package de.myocd.gomusic

import android.content.Context
import kotlin.jvm.Volatile

/**
 * 26.11.87 起日志默认全关；26.12.26 改为开发者模式可选落盘；
 * 26.12.27 修「打开瞬间闪退」：
 *
 *  - [init] / [installCrashHandler] / [path] 恢复为**真正 no-op**，
 *    Activity / Service 的 onCreate 完全不触碰 DevLog；
 *  - 26.12.26 把空壳函数体改成字符串拼接后，[res] 在**默认关闭时**
 *    也会把 `r.body?.string()` 的整份响应体复制一遍（网易云首页并发
 *    多个请求，每个几十 KB~几 MB），这是明确的性能回归。现在每个方法
 *    第一行先判断 [logOn]，关闭时连参数都不拼、连 DevLog 类都不加载。
 *  - [logOn] 由 DevLog 开关统一同步。
 */
object NmLog {

    /** 由 DevLog.setEnabledInternal 同步；默认 false */
    @Volatile var logOn = false

    fun init(@Suppress("UNUSED_PARAMETER") ctx: Context) { /* no-op：启动路径零触碰 */ }

    fun path(): String = ""   // 设置页改读 vm.devLogPath，不再从这里取

    fun installCrashHandler(@Suppress("UNUSED_PARAMETER") ctx: Context) { /* no-op */ }

    fun caught(where: String, e: Throwable) {
        if (!logOn) return
        DevLog.note("[$where] ${e.javaClass.simpleName}: ${e.message}")
    }

    fun req(url: String) {
        if (!logOn) return
        DevLog.note("[REQ] $url")
    }

    fun res(url: String, code: Int?, body: String?) {
        if (!logOn) return
        DevLog.note("[RES] $url code=$code body=${body.orEmpty()}")
    }

    fun err(url: String, e: Throwable) {
        if (!logOn) return
        DevLog.note("[ERR] $url ${e.javaClass.simpleName}: ${e.message}")
    }

    fun note(s: String) {
        if (!logOn) return
        DevLog.note(s)
    }

    fun crash(t: Throwable, where: String = "") {
        if (!logOn) return
        DevLog.sync("\n!!! CRASH $where\n${t.stackTraceToString()}\n")
    }
}
