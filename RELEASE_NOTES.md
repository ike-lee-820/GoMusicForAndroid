# GoMusic 26.12.60

versionCode 264 / versionName `26.12.60`。**修复播放状态上报 `IOException: Canceled`**。

改动前建了回滚点：远端 tag `backup-26.12.59` 与分支 `backup/pre-26.12.60`，均指向 `f028fc5`（26.12.59）。
本版只改 `Netease.kt`、`MainViewModel.kt`（+35 / −16）。

## 一、8009ms 的 Canceled 是本地闸门，不是服务端结果

日志：

```
<<< ERROR  java.io.IOException: Canceled
    at okhttp3.internal.http.RetryAndFollowUpInterceptor.intercept(...:72)
    at de.myocd.gomusic.Netease.get(Netease.kt:257)
    at de.myocd.gomusic.Netease.submitPlayState(Netease.kt:2967)
<<< 耗时 8009 ms
```

`RetryAndFollowUpInterceptor:72` 的 `Canceled` 是 OkHttp **`callTimeout` 触发 `call.cancel()`** 抛的，8009ms 正好命中 26.12.59 新建 `playStateClient` 的 `callTimeout(8s)`。跟 26.12.29 修 `/song/url/match` 的 3710ms / 26.12.31 修 v1 的 4003ms 是同一类问题：relay 要回源做会话追踪与播放模式记录，天然比普通查询慢，8 秒闸门把它砍了，`tries=1` 不重试，一次上报就此丢失。

| | 旧 | 新 |
|---|---|---|
| connectTimeout | 3s | 4s |
| readTimeout | 5s | 15s |
| callTimeout | **8s** | **25s** |

这个客户端是 fire-and-forget 的独立客户端，与播放链路、同步客户端物理隔开，请求跑在 IO 协程里 —— 放宽不阻塞起播、不占播放连接池。

## 二、改走短 URL 通道

26.12.59 复用了 `get()` 的通用拼接，把 1306 字符登录 cookie 一起塞进 query：

```
…?id=65171&progress=0&unblock=true&randomCNIP=true&cookie=<1306 字符>&timestamp=…
```

而接口示例形态是 `?id=65171&progress=0&unblock=true&randomCNIP=true&cookie=`（**cookie 空**）。现在 `submitPlayState` 显式带一个空 `cookie` 参数、并把 `cookieOverride` 置空串，`get()` 的 `ck.isNotBlank()` 判定便不会再自动追加长凭证：

```
…?id=65171&progress=0&cookie=&unblock=true&randomCNIP=true&timestamp=…
```

- 不复制 URL 拼接、不改 `get()` 对其他接口的行为
- 不动全局 `Netease.cookie`（26.12.30 的全局 cookie 踩踏就是这么来的）
- 调用方显式传非空 `cookieOverride` 时，空参数不再加入，仍只有一个 `cookie` 键
- `sessionId` 依旧不传，由后端自动生成

## 三、日志区分

`code()==-1`（无业务码）时记「本地取消/超时（无业务码），本次上报未送达」，与真正的业务 `code=xxx` 分开，下次一眼能判是本地闸门还是服务端拒绝。

## 等效验证

| 组 | 结果 |
|---|---|
| 超时 | 8009/12000/24000ms 旧 8s 全 Canceled，新 25s 全 OK ✅ |
| 短 URL | 参数集合与示例一致（多 `get()` 统一加的 timestamp），无长凭证；显式凭证时仅一个 cookie 键 ✅ |
| 隔离 | 单次 `tries=1`、独立客户端、cookieOverride、异常兜底 ✅ |
| 一次语义 | 三触发点 / 600ms 幂等窗口 / 600ms 取 duration / IO 发请求全未改 ✅ |
| 日志 | 本地取消单独标记 ✅ |
| 完整性 | 括号平衡与基线一致 ✅ |

## 说明

- 「每一次切歌 / 播放歌曲请求一次」仍是硬约束：本版**没有**加重试、没有并发双发、没有超时换线路补发；只是让这一次请求不再被本地闸门提前砍掉。
- 若某条线路上的 relay 路径本身不通，日志会出现「本地取消/超时」，可在设置里手动指定线路②再试；本版不改变线路选择策略。
- 不带 cookie 意味着后端按 `sessionId` 自动生成匿名会话；若后续确认后端需要 cookie 关联账号，在 `MainViewModel.reportPlayState` 里把 `Prefs(app).nmCookie` 传回 `submitPlayState` 即可，其余链路不动。
- 你附的链接解析服务报「资源解析服务请求失败」，沙盒直连该域仍 403，**没读到接口返回示例、未做实机联网验收**，以 CI 编译＋签名校验为准。建议开网络日志确认切歌时出现一条 `cookie=` 为空的 `/relay/play/state/submit` 与 `提交播放状态 … -> 成功`。
- 26.12.59 及更早改动全部保留。
