package de.myocd.gomusic

import okhttp3.Interceptor
import okhttp3.Response

/**
 * 26.12.28：开发者日志的**编译期隔离层**。
 *
 * 26.12.26 / 26.12.27 两版「打开瞬间闪退」的根本教训：
 * `OkHttpClient.Builder.devLogged()` 的 lambda 字节码里直接写了
 * `DevLog.isOn()` / `DevLog.log()`，于是构造 `object Http`（启动必经）
 * 时 ART 就要链接 `DevLog` 类；类验证 / 初始化失败抛的是
 * `ExceptionInInitializerError` / `VerifyError`（Error，不是 Exception），
 * 且发生在 `runCatching { ... }` **之外**，26.12.27 的兜底完全拦不住。
 *
 * 本文件：
 *  - 不 import DevLog，不引用任何 Android Q+ API，不含任何静态初始化；
 *  - `devLogged()` 只认这里的一个可空接口，默认 null 时直接放行；
 *  - 只有用户在设置里**主动打开**日志开关，`DevLog` 才被挂到 [sink]，
 *    那一刻才加载 DevLog 类，且整个挂接过程在 ViewModel / Activity 里
 *    都包了 runCatching。
 *
 * 结果：默认状态下 App 启动链路的字节码里**不存在** DevLog 类。
 */
object LogHook {

    interface Sink {
        fun note(s: String)
        fun intercept(chain: Interceptor.Chain): Response
    }

    @Volatile var sink: Sink? = null
    @Volatile var enabled = false
    @Volatile var pathText = "/storage/emulated/0/Download/gomusic/log/gomusic-network.log"
    @Volatile var bytesWritten = 0L
}
