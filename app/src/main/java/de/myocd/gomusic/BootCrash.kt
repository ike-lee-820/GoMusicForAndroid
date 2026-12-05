package de.myocd.gomusic

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 26.12.28：**零依赖的崩溃落盘**，用来终止「盲猜式修闪退」。
 *
 * 只用 java.io + Context.getExternalFilesDir（App 私有外部目录，
 * **不需要任何存储权限**），不碰 MediaStore、不碰 DevLog、不碰
 * kotlinx、不做字符串模板以外的任何复杂逻辑。所有代码都在
 * try/catch(Throwable) 里；即便它自己失败也绝不抛出去。
 *
 * 若 App 仍闪退，取这个文件即可拿到真实堆栈：
 *   adb shell cat /sdcard/Android/data/de.myocd.gomusic/files/crash/last_crash.txt
 */
object BootCrash {

    fun install(ctx: Context) {
        try {
            val app = ctx.applicationContext
            val prev = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                try {
                    val dir = File(app.getExternalFilesDir(null), "crash")
                    dir.mkdirs()
                    val head = buildString {
                        append("time=").append(
                            SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
                        ).append('\n')
                        append("thread=").append(thread.name).append('\n')
                        append("app=26.12.28\n\n")
                    }
                    FileOutputStream(File(dir, "last_crash.txt"), false).use { f ->
                        f.write(head.toByteArray(Charsets.UTF_8))
                        f.write(error.stackTraceToString().toByteArray(Charsets.UTF_8))
                        error.cause?.let { c ->
                            f.write("\n\n===== CAUSE =====\n".toByteArray(Charsets.UTF_8))
                            f.write(c.stackTraceToString().toByteArray(Charsets.UTF_8))
                        }
                    }
                } catch (_: Throwable) {
                }
                try {
                    prev?.uncaughtException(thread, error)
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }
}
