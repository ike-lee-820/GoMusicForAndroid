# GoMusic 26.12.31

versionCode 235 / versionName `26.12.31`。这版结论很干脆：**v1 从来没拿到过一次服务端响应，全是本地超时**，所以「所有档位都没地址」「变灰」「风控」这些判断全是假的。

## 日志里的硬证据

```
[#30] /song/url/v1?id=64465&level=standard&...  <<< ERROR IOException: Canceled
      at okhttp3.internal.http.RetryAndFollowUpInterceptor.intercept(:72)
      耗时 4003 ms
[#23] ... 4005 ms   [#31] ... 4012 ms
[NOTE] 单次请求失败：/song/url/v1 -> timeout   ×6
[NOTE] 音质 standard 未命中（无有效响应）
[NOTE] v1 全档位无地址，开始 match 解灰
```

- `RetryAndFollowUpInterceptor:72` 的 `IOException: Canceled` 是 **OkHttp `callTimeout=4s` 触发 `call.cancel()`** 抛的，不是用户取消、不是服务端拒绝；
- 4003 / 4005 / 4012ms 这么整齐，正是同一个 4 秒闸门；另 6 条 `timeout` 是 `readTimeout=3s`；
- 上一份日志里同一部署：`/register/anonimous` 1665ms、`/song/order/update` 1944ms、`/simi/artist` 1596ms（`cfWorker dur=969~1429ms`）。**服务本身就要 1.5~2 秒**，v1 还要带 1350 字符 cookie 再回源取地址；
- 并发放大：`tryLevel` 每档 2 变体 × probe 4 档 × 同时两首歌 = **16 个请求**，而 `maxRequestsPerHost=8`，一半在排队；排队时间也算进 `callTimeout` → 全军覆没。

## 改了什么

**① 给足时间（核心）**

| | 旧 | 新 |
|---|---|---|
| connectTimeout | 2s | 3s |
| readTimeout | 3s | 8s |
| callTimeout | 4s | 10s |
| maxRequestsPerHost | 8 | 16 |
| 总预算 | 12s | **20s** |

`urlClient` 与 `prefetchClient` 同口径。20 秒只是异常上限：正常 probe 是一轮并发 RTT（约 2~3 秒）就返回，不会每首歌都等 20 秒；留出的预算让 match 解灰（12s）和游客 cookie 兜底真正跑得完。

**② 短 URL 通道（对应你贴的三条 `cookie=` 空地址）**

`tryLevel` 仍是两个并发变体，请求数不变，但职责分开了：
- **A**：带登录 cookie —— 争取 lossless / hires 等需要登录态的高音质；
- **B**：`omitCookie=true` 的短 URL，保留 `realIP=116.25.146.177` —— 1306 字符 cookie 编码后 1350，拼进 query 明显拖慢 v1；免登录通道本来就能拿 standard / exhigh。

谁先返回用谁，按 `chain` 从高到低选档的逻辑不变。即使短变体在你这个部署上不返回地址，**A 通道也不再被 4 秒砍掉**，双保险。

**③ 免登录 301 不再误杀**

短变体返回 `301 需要登录` 是预期行为，以前 `rs.any { isBlocking }` 会因为这一条直接终止整条降档链，哪怕 A 已经拿到地址。现在只有所有有效响应都命中真风控（460 / -462 / 10004…）才 Blocked。

**④ 日志不再混淆本地超时与业务结果**

`getOnce` 把 `Canceled` 记为「本地 callTimeout 取消（服务端未返回，非业务结果）」、`SocketTimeout` 记为「本地 readTimeout」；`tryLevel` 诊断额外标出「无响应 N/2」。下次一眼能分辨是网络慢、风控还是真的没音源。

等效验证 4 组：旧 3s/4s + 2s 排队在服务端 2.4s 时必然 Canceled、新 8s/10s 得到 OK@4400ms；16 个请求在新 host 上限下排队为 0；Blocked 判定「长 200 + 短 301」不终止、「双 460」仍终止；20s 预算足够覆盖 probe + match + 游客兜底。

## 请你验证

装完**重开一次 App** 播在线歌。现在日志应该出现真正的 `<<< RESPONSE` 与 `音质 xxx 未命中 code=… url=… msg=…`；如果仍是 `本地 callTimeout 取消`，那就是这个部署在 v1 上确实超过 10 秒，把耗时贴给我，我再按真实数字调。

顺带确认：**26.12.30 的凭据脱敏已生效** —— 你这次贴的日志里 cookie 全是 `[已脱敏 len=… fp=…]`，没有明文。

## 说明

- 你附的三条 `https://mapi.myocd.de5.net/song/url/v1?...&cookie=` 链接，资源解析服务全部报「请求失败」，沙盒直连该域也仍 403，**我没能实测不带 cookie 的 v1 到底返回什么**；短通道是按你给的 URL 形态和免登录接口行为设计的，不是实测结论。
- **未做实机播放/画面验收**，以 CI 编译＋签名校验为准。
- 下载弹窗的音质探测同样走 `urlClient`，超时放宽后最坏会多等几秒，但结果更准。
- match 解灰仍带登录 cookie、仍用独立 12s 客户端；本版未改它的请求形态。
- 26.12.30 的游客 cookie 局部化、写接口 401 熔断，26.12.29 的脱敏与 12s match 客户端，26.12.28 的编译期隔离，以及更早改动全部保留。
