# GoMusic 26.12.28

**只做一件事：让 App 能打开。** versionCode 232 / versionName `26.12.28`。

## 先说清楚前两版为什么没修好

26.12.26 加入开发者日志后开始闪退。26.12.27 我判断是「启动期初始化环」，做了 `NmLog` no-op、惰性拦截器、runCatching 兜底、崩溃自愈 —— **结果依旧闪退**。

复查后真正的问题是：26.12.27 的 `devLogged()` 写成了

```kotlin
addInterceptor { chain ->
    runCatching { DevLog.isOn() }
    if (on) DevLog.log(chain) else chain.proceed(...)
}
```

这个 lambda 的**字节码里带着 `DevLog` 类型引用**。构造 `object Http`（启动必经）时 ART 就要链接/验证 `DevLog` 类；`ExceptionInInitializerError` / `VerifyError` 是 **Error**，而且发生在 lambda 类被加载的那一刻，在 `runCatching { ... }` **执行之外** —— 所以 26.12.27 的所有兜底根本拦不住。

前两版都是在**没有真实崩溃栈**的情况下盲改日志初始化路径，这是没修好的原因。

## 这版做了什么

### 1. 编译期隔离（核心）

新增 `LogHook.kt`：纯 Kotlin 间接层，只依赖 okhttp 的 `Interceptor`，**不引用 DevLog、不引用任何 Android Q+ API、无任何静态初始化**。

```kotlin
object LogHook {
    interface Sink { fun note(s: String); fun intercept(chain): Response }
    @Volatile var sink: Sink? = null
}
```

`devLogged()` 现在只认 `LogHook.sink`，默认 `null` 时直接 `chain.proceed()`。全项目默认启动链路（`object Http` 构造、`MainViewModel.init`、`MainActivity.onCreate`、`NmLog`、8 个 OkHttpClient、`PlaybackService`、`WebViewUi`、设置页）的**代码里已无 `DevLog` 类型引用** —— 默认状态整个 `DevLog` 类不会被加载。

`DevLog` 只在用户**主动打开设置里的日志开关**时被挂到 `LogHook.sink`；若开关是上次持久化的，则推迟到 `onResume`（App 已完成首帧、活到前台）由 `resumeDevLog()` 挂接，整段 `runCatching(Throwable)`，Error 也吞掉，不会再变成「打开瞬间闪退」。

### 2. 启动期全兜底

`MainActivity.onCreate` 删掉 26.12.26 引入的 `NmLog.init` / `CrashHandler.install` 调用；`ImageCache.init`、`BootCrash.install`、权限申请、`handleLink` / `playExternalAudio`、`onResume` 的每一项、`MainViewModel.init` 的 `Netease.cookie` / `L10n.choose` / `InsertLib.ensure` / `refreshDevLogInfo` 全部独立 `runCatching`。任何一项失败都只丢该功能，不带崩进程。

`NmLog` 改为全部转发 `LogHook`，关闭时只有一次 volatile 读，零字符串拼接、零 DevLog 引用。

### 3. 崩溃落盘（终止盲猜）

新增 `BootCrash.kt`：**纯 java.io + `getExternalFilesDir`（App 私有外部目录，不需要任何存储权限）**，不碰 MediaStore、不碰 DevLog、不碰 kotlinx，4 层 `catch (Throwable)`，并保留系统默认异常处理器。任何未捕获异常（含 Error）都会写：

```
/sdcard/Android/data/de.myocd.gomusic/files/crash/last_crash.txt
```

取回命令：

```bash
adb shell cat /sdcard/Android/data/de.myocd.gomusic/files/crash/last_crash.txt
```

文件管理器找不到时，也可以 `adb shell run-as de.myocd.gomusic cat files/crash/last_crash.txt`（私有目录无需 root）。

## 保留

26.12.26 的「我的」页连点五次开启、设置里管理/关闭/清空、单文件不限大小不轮转、全部 URL / Query 参数 / 请求头 / 请求体 / 耗时 / 响应头 / 响应正文全文、9 个客户端覆盖、播放器媒体 URL 与 WebView 资源 URL 全部保留。26.12.27 的崩溃自愈保留。26.12.25 及更早改动同样保留。

唯一行为差异：持久化的日志开关不再在启动瞬间恢复，而是在 App 活到前台后恢复；设置页状态显示改读 `LogHook`（不再加载 DevLog）。

## 说明

- 沙盒仍无实机，**这次不敢再说「已验证能打开」** —— 以 CI 编译＋签名校验为准。
- 装完请先在系统「应用信息」里确认版本号是 **26.12.28**（若仍是 26.12.26/27，说明没覆盖安装成功）。
- 若 26.12.28 仍闪退，请把 `last_crash.txt` 里 `FATAL` 之后那一段发我 —— 那是真实堆栈，我按栈改，不再猜。
