package de.myocd.gomusic

import android.content.Context

/**
 * 26.11.87 起日志默认全关；26.12.26 起改为「开发者模式」的可选落盘。
 *
 * 这里保留同名空壳签名，让上百个调用点无需改动：
 *  - 未开启开发者模式 / 未打开「输出网络日志」时，全部方法直接返回，
 *    不创建文件、不启动线程、不写任何内容；
 *  - 开启后 note / req / res / err / crash 都写进
 *    Download/gomusic/log/gomusic-network.log，与 OkHttp 拦截器共用同一文件。
 */
object NmLog {

    fun init(ctx: Context) { DevLog.init(ctx) }

    fun path(): String = DevLog.path()

    fun installCrashHandler(ctx: Context) { DevLog.installCrashHandler(ctx) }

    fun caught(where: String, e: Throwable) {
        DevLog.note("[$where] ${e.javaClass.simpleName}: ${e.message}")
    }

    fun req(url: String) { DevLog.note("[REQ] $url") }

    fun res(url: String, code: Int?, body: String?) {
        DevLog.note("[RES] $url code=$code body=${body.orEmpty()}")
    }

    fun err(url: String, e: Throwable) {
        DevLog.note("[ERR] $url ${e.javaClass.simpleName}: ${e.message}")
    }

    fun note(s: String) { DevLog.note(s) }

    fun crash(t: Throwable, where: String = "") {
        DevLog.sync("\n!!! CRASH $where\n${t.stackTraceToString()}\n")
    }
}
