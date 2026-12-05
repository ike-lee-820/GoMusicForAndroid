package de.myocd.gomusic

import android.content.Context

/**
 * 26.12.28：全部转发到 [LogHook]，**本文件不再引用 DevLog**。
 *
 * 上百个调用点因此完全不参与 26.12.26/27 的启动期类加载问题；
 * 日志关闭时只有一次 volatile 读，连字符串都不拼。
 */
object NmLog {

    fun init(@Suppress("UNUSED_PARAMETER") ctx: Context) { /* no-op */ }
    fun installCrashHandler(@Suppress("UNUSED_PARAMETER") ctx: Context) { /* no-op */ }
    fun path(): String = LogHook.pathText

    private fun emit(s: String) {
        if (!LogHook.enabled) return
        runCatching { LogHook.sink?.note(s) }
    }

    fun caught(where: String, e: Throwable) {
        if (!LogHook.enabled) return
        emit("[$where] ${e.javaClass.simpleName}: ${e.message}")
    }

    fun req(url: String) {
        if (!LogHook.enabled) return
        emit("[REQ] $url")
    }

    fun res(url: String, code: Int?, body: String?) {
        if (!LogHook.enabled) return
        emit("[RES] $url code=$code body=${body.orEmpty()}")
    }

    fun err(url: String, e: Throwable) {
        if (!LogHook.enabled) return
        emit("[ERR] $url ${e.javaClass.simpleName}: ${e.message}")
    }

    fun note(s: String) {
        if (!LogHook.enabled) return
        emit(s)
    }

    fun media(url: String, extra: String = "") {
        if (!LogHook.enabled) return
        emit("[MEDIA] $url $extra")
    }

    fun crash(t: Throwable, where: String = "") {
        if (!LogHook.enabled) return
        emit("\n!!! CRASH $where\n${t.stackTraceToString()}\n")
    }
}
