package de.myocd.gomusic

import android.content.Context

/**
 * 26.12.27：恢复为 no-op。
 * 26.12.26 让它去装全局未捕获异常处理器，而那个处理器又引用 DevLog，
 * 等于在 Activity.onCreate 再次把 DevLog 拉进启动链路。开发者模式的
 * 崩溃栈由 DevLog.sync / NmLog.crash 按需写入，不再改系统默认行为。
 */
object CrashHandler {
    fun install(@Suppress("UNUSED_PARAMETER") ctx: Context) { /* no-op */ }
}
