# GoMusic 26.12.30

versionCode 234 / versionName `26.12.30`。这版**完全按你贴的日志改**，找到了「所有在线歌曲无法播放」的真正原因。

## 日志里三条证据，指向同一个根因

**① 同一毫秒两条「已设置 cookie」**

```
19:34:05.948 已设置 cookie，包含键：MUSIC_R_T,MUSIC_A_T,__csrf,MUSIC_SNS,MUSIC_A,os（长度 1036）
19:34:05.949 已设置 cookie，包含键：MUSIC_A_T,MUSIC_R_U,__csrf,MUSIC_R_T,MUSIC_SNS,MUSIC_U,...（长度 1306）
```

1036 是**游客 cookie**，1306 是**登录 cookie**。`resolveAudioUrl` 的最后兜底以前是这么写的：

```kotlin
val saved = cookie
cookie = anon          // 全局改成游客
try { ...取地址... } finally { cookie = saved }
```

`Netease.cookie` 是全局可变状态。64517 与 64496 两首歌几乎同时走兜底：A 改成游客、B 保存的 `saved` 可能已经是游客、A 的 finally 再写回自己的 `saved`……**最终全局登录态会被踩成游客态或半游客态**。之后每一次 `/song/url/v1`、`/song/order/update` 都带错凭证 → 日志里的「所有档位与兜底方式都没有拿到播放地址」和 `401 无权限操作歌单` 同时出现，不是两个独立 bug。

**② `/register/anonimous` 带着登录 cookie 去请求**

```
[#53] GET /register/anonimous?...&cookie=[已脱敏 len=1350 ...]  →  {"code":400}
```

匿名注册接口必须**完全不带 cookie**。但 `getOnce()` 无条件把 1306 字符登录 cookie 拼进 URL，服务端直接回 400；所以游客兜底时好时坏，日志里一次 200、一次 400。

**③ `/song/order/update` 401 每次强同步重复打**

```
{"code":401,"message":"无权限操作歌单"}
```

多半是订阅歌单没返回 `creator.userId`、被判成可写。写一次被拒后，强同步每次进 App 都再打一遍，既刷屏又掩盖真问题。

## 改了什么

**① 游客 cookie 彻底局部化（核心）**
- `getOnce()` 新增 `cookieOverride` / `omitCookie`，`tryLevel` 透传；
- 游客兜底改成 `tryLevel(id, lv, client, cookieOverride = anon)`，**删掉 `cookie = anon` / `cookie = saved` / finally** —— 全局登录态一个字节都不动，并发安全；
- `anonCookie()` 用 `omitCookie = true` 请求，响应里的 `Max-Age / Expires / Path` 走 `normalizeCookie` 清洗，同步块保证并发只发一次。

**② 写接口 401/403 熔断**
- `playlistWritable(pid)` + `markWriteDenied()`；`songOrder` / `playlistAddBatch` / `playlistDel` 入口统一检查，收到 401/403/301 记入本次会话黑名单；
- 强同步的 force 补传 / 排序，以及 `reconcilePlaylistToCloud` 都加了 `playlistWritable` 与原有 `cloudReadOnly` 双保险。

**③ 下次不用再猜**
- `tryLevel` 每档未命中都写 `音质 xxx 未命中 code=… url=空/有 msg=…`；登录态失效、460 风控、`200 但 url:null` 一眼可判。

**④ 日志脱敏修一处误伤**
- `;` 不再被当作 URL 参数前导，URL 正则**只作用于含 `://` 的行**；响应体 JSON 先整段替换，仍是完整合法文本（之前 `;MUSIC_R_T=...` 被吃到行尾，把 body 截断）。等效验证覆盖 URL 编码/解码、Query 块、请求头、响应体，凭据零残留、`json.loads` 通过、尾换行保留。

## 请你验证两件事

1. **装完先重开一次 App 再播在线歌**。全局 cookie 不再被游客态污染，v1 应该能正常拿到地址。
2. **如果还是不行**，现在日志里会有 `音质 xxx 未命中 code=… url=… msg=…`，把从 `[NOTE] 开始取播放地址 id=…` 到 match 之前那几段贴给我，直接就能判是登录态、风控还是变灰。

另外再提醒一次：上一轮那份 `MUSIC_U` 已经公开过，**建议退出登录重新登录一次**（会换掉凭证）；本版不再改全局 cookie，重登后也不会被兜底覆盖。

## 说明

- 沙盒对 `mapi.myocd.de5.net` 仍 403，**未做实机播放/同步验收**，以 CI 编译＋签名校验为准。
- 你附的 3 个 Cloudflare NEL 上报链接和 4 个接口链接在解析服务里都请求失败，不影响本次判断；日志正文已经足够。
- 这版**没动** v1 的请求形态（cookie 仍在 query、`unblock` / `randomCNIP` 仍在），只修凭证被污染这件事。
- 26.12.29 的脱敏 / match 12s 客户端、26.12.28 的编译期隔离与更早改动全部保留。
