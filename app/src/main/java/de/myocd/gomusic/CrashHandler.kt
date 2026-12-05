package de.myocd.gomusic

import android.content.Context

/** 26.12.26：开发者模式开启时才把崩溃栈写进日志，否则不改系统默认行为。 */
object CrashHandler {
    fun install(ctx: Context) { DevLog.installCrashHandler(ctx) }
}
