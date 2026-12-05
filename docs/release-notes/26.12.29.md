# GoMusic 26.12.29

versionCode 233 / versionName `26.12.29`。**这一版只根据你贴的真实网络日志改，不再猜。**

## 先说一个好消息

你贴的堆栈里有这一行：

```
at de.myocd.gomusic.DevLog.log(DevLog.kt:397)
at de.myocd.gomusic.DevLog$Sink.intercept(DevLog.kt:138)
```

说明 **26.12.28 已经能正常启动、日志开关能开、拦截器在工作**——「打开瞬间闪退」这次确实好了。这条日志是播放时发的，不是启动崩溃。

## 这条日志说了什么

```
GET /song/url/match?id=64465&unblock=true&randomCNIP=true&cookie=...&timestamp=...
<<< ERROR  java.net.SocketTimeoutException: timeout
<<< 耗时 3710 ms
```

`/song/url/match` 是**解灰兜底最后一步**：只有 `/song/url/v1` 全部音质档位都没拿到地址，才会走到它。所以这条日志真正在说：

1. 这首歌（64465）的 v1 全档位未命中 —— 这是「在线歌曲播不了」的上游原因；
2. 最后一步 match 解灰要带登录 cookie 去匹配第三方音源、服务端还要二次回源，**天然比 v1 慢**；
3. 但它复用了取地址专用的 `urlClient`，`callTimeout = 4s` —— 于是 3710ms 必然超时，兜底等于永远失败。再叠加 `resolveAudioUrl` 的 6 秒总截止，后面的逐档降档、游客 cookie 重试也常被提前砍掉。

## 改了什么

**① 解灰兜底不再被 4 秒掐死**
- 新增 `matchClient`：connect 3s / read 10s / call 12s、独立调度池与连接池，只给 `/song/url/match` 用，不和取地址抢连接。
- 取地址总预算 **6s → 12s**；单次 v1 仍是 4s 短超时，不受影响。
- match 开始 / 返回但无地址 / 失败三条加进日志，下次一眼能看出卡在哪。

**② 日志里的登录凭据脱敏（重要）**

你把 `MUSIC_U`、`__csrf` 整份 Cookie 贴出来了，而 26.12.28 的日志会把它们明文写进 `Download/gomusic/log/gomusic-network.log`。现在写盘前统一 scrub：

- 覆盖 `cookie=` URL 参数（编码 / 解码两种形态）、Query 参数块、请求头 `Cookie` / `Authorization` / `Set-Cookie`、响应体 JSON 里的 `cookie` / `token` 字段；
- 值替换成 `[已脱敏 len=257 fp=a13d737b]` —— **保留参数名、个数、长度、顺序和不可逆指纹**，排查该有的信息一个不少，但值不可复原、不能拿去登录；
- 其余 URL、参数、响应正文**全文照旧保留**，单文件不限大小不轮转也不变。

等效验证跑了 6 组：URL 编码/解码、Query 块、请求头、响应体、普通歌词响应；凭据零残留，非敏感字段原样。

## 两件需要你做的事

**1. 这份 Cookie 已经公开，请让它失效。** 在 App 里退出登录再重新登录（会换掉 `MUSIC_U`）；最稳妥是改一次网易云密码。旧日志文件和这段对话里的那份都当已泄露处理。26.12.29 之后生成的日志不会再有明文凭据，但**之前那份**建议手动删：`Download/gomusic/log/gomusic-network.log`。

**2. 还差一段日志才能定位 v1 为什么全空。** 这条只是最后一步，我需要从

```
[NOTE] 开始取播放地址 id=64465 起始档位=...
```

开始、到这条 match 之前的那几段 `/song/url/v1` 请求（尤其是 `<<< RESPONSE` 里的 Status 和 Body `code` / `message` / `data[0].url`）。常见就这么几种：登录态失效返回 301/401、460 cheating 风控、`code:200` 但 `url:null`（歌曲变灰/无版权）、或超长 cookie 被服务端截断。看到响应正文就能直接判，不用再猜。

## 说明

- 沙盒对 `mapi.myocd.de5.net` 仍 403，**未做实机联网/播放验收**，以 CI 编译＋签名校验为准。
- 这一版**没有**改动 v1 的请求形态（cookie 仍在 query、`unblock` / `randomCNIP` 仍在）—— 没有证据前不动它，避免把能播的歌也弄坏。
- 26.12.28 的编译期隔离（LogHook / BootCrash / 启动全兜底）、26.12.27 及更早改动全部保留。
