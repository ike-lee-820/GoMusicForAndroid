# GoMusic 26.12.27

修 26.12.26 的**「打开瞬间闪退」**。versionCode 231 / versionName `26.12.27`。

## 根因

26.12.26 把开发者日志接进了启动链路，形成一条初始化环：

```
MainActivity.onCreate
  → NmLog.init(ctx)            （26.12.26 前是 no-op，现在指向 DevLog）
  → DevLog.init(ctx)
  → Prefs(ctx) → Http.json
  → object Http 初始化 → OkHttpClient.Builder.devLogged()
  → DevLog.interceptor        （直接读 DevLog 字段）
```

`object Http` 一旦创建就**强制加载 `DevLog` 类**，而 `DevLog` 里含 `MediaStore.Downloads` 等 API 29+ 才有的符号；部分设备 / ART 在类初始化阶段解析失败会直接抛 `ExceptionInInitializerError`，表现就是一点图标就退出。`CrashHandler.install` 又在 `onCreate` 里再次把 DevLog 拉进来。

第二个明确回归：`NmLog.res(url, code, t)` 的 `t` 是 `r.body?.string()` 的**整份响应体**。26.12.25 的空壳函数体什么都不做；26.12.26 改成字符串拼接后，**即使日志默认关闭**，每个请求也会复制一遍完整响应体 —— 首页并发多个接口时内存与 GC 压力陡增。

## 修复

1. **启动路径零触碰 DevLog**：`NmLog.init` / `NmLog.installCrashHandler` / `NmLog.path` / `CrashHandler.install` 全部恢复为真正 no-op。`MainActivity.onCreate` 与 `PlaybackService.onCreate` 的 4 个调用不再加载 DevLog，也不再安装全局未捕获异常处理器（26.11.87 的系统默认行为恢复）。
2. **惰性拦截器**：`devLogged()` 从 `addInterceptor(DevLog.interceptor)` 改为 `addInterceptor { chain -> if (DevLog.isOn()) DevLog.log(chain) else chain.proceed(...) }`。`object Http` 构造时只创建一个 lambda，**不加载 DevLog 类**；`DevLog` 类初始化失败、日志写入异常都用 `runCatching` 降级成「不记日志」，绝不影响一次普通网络请求。
3. **NmLog 短路**：新增 `@Volatile var logOn`（由 DevLog 开关同步），`req / res / err / note / caught / crash` 6 个方法首行 `if (!logOn) return` —— 关闭时连参数都不拼、连 DevLog 类都不加载。
4. **按需初始化 + 顺序安全**：`MainViewModel.init` 只有「开发者模式 + 日志开关」都开着才 `runCatching { DevLog.init(app) }`；`refreshDevLogInfo()` 改读 `prefs`（原本读的是声明在类体后面的 state 属性，在 init 里访问会崩）且用 `&&` 短路，默认状态完全不触碰 DevLog。设置页也去掉了对 DevLog 的直接引用。
5. **崩溃自愈**：开着日志时写 `devLaunching=true`，`MainActivity.onResume` 或启动 8 秒后清除。若上次开着日志却没活到前台（启动崩溃），下次冷启动自动把 `devLogToFile` 关掉 —— **开发者模式本身保留**，用户可随时重新打开，不会出现「开了日志就永远打不开 App」。

## 保留

26.12.26 的「我的」页连点五次开启、设置里管理/关闭/清空、单文件不限大小不轮转、全部 URL / Query 参数 / 请求头 / 请求体 / 耗时 / 响应头 / 响应正文全文、9 个 OkHttp 客户端覆盖、播放器媒体 URL 与 WebView 资源 URL、日志凭据提示全部保留。26.12.25 及更早改动同样保留。

## 说明

- 你附的文档解析服务仍报「请求失败」，沙盒直连索引 403、本地 Gradle 分发 403 —— **未做实机画面 / 听感验收**，以 CI 编译＋签名校验为准。若你的设备上仍闪退，请提供 logcat 中 `FATAL EXCEPTION` 那一段（可在「开发者模式」关闭状态下用 `adb logcat -b crash` 取），我按栈精确修。
- 开启日志后首次网络请求才会加载 DevLog 类；即便这一步在个别设备失败，也只是不写日志，网络与播放照常。
