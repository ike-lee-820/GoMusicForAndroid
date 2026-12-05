# GoMusic 26.12.33

versionCode 237 / versionName `26.12.33`。按你的要求，**线路只留两条**：

| 序号 | 线路 |
|---|---|
| ① | `music.proxy.iobit.de5.net` |
| ② | `mapi.myocd.de5.net` |

③ vercel / ④ api.driveme.zh.kg / ⑤ ocdmusic.ccwu.cc 全部移除。

## 改了什么

- `RouteManager.ROUTES` 缩成两条，**启动测速仍是并发竞速、最先拿到 HTTP 响应的那条生效**，7.5 秒硬截止不变。
- `FALLBACK_INDEX` 由 4 改为 **1（线路②）**：测速完成前固定用原项目一直在用的 `mapi.myocd.de5.net`。原来的线路⑤已经不存在，不能继续拿它当兜底。
- `Prefs` 的 `route_manual` 默认值、`MainViewModel` 的 `routeManual` / `routeHost` 初值、`routeMs` 长度全部改成按 `ROUTES.size` 取；设置页两个 chip 显示 `1.` / `2.`，正好对应 ①②，「测试线路」只跑这两条并显示各自耗时。
- **旧设备上存过 `route_manual=4` 也不会出错**：`RouteManager.init()` / `setManual()` / `syncRouteState()` 都有 `coerceIn(0, ROUTES.lastIndex)`，会自动夹到 1。
- WebView 登录态 Cookie 白名单只保留 `.myocd.de5.net` / `.iobit.de5.net`，删掉另三条域名。
- 插入曲库的索引竞速由 6 路变成 **3 路**（原 cloud 地址 + ①② 同路径），静默逻辑与 9 秒截止不变。

自动选择开关、手动指定、回前台/恢复联网重测速、动态 `NM_BASE`、26.12.32 的索引每次启动加载与歌单删除双路重放，全部不动。

## 说明

- 你附的 5 个链接在资源解析服务里仍全部「请求失败」，沙盒直连两条线路也仍 403，**这两条线路的真实可达性没实测**，实际选哪条以设备上测速结果为准。
- **未做实机画面/播放/同步验收**，以 CI 编译＋签名校验为准。
- 26.12.31 的 v1 超时放宽、26.12.30 的游客 cookie 局部化、26.12.29 的日志脱敏及更早改动全部保留。
