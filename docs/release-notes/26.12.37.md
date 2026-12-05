# GoMusic 26.12.37

versionCode 241 / versionName `26.12.37`。**修的就是「依旧没有获取/插入离线曲库」——是我 26.12.36 亲手引入的回归。**

## 真因

26.12.36 把索引来源改成 `index.html` 时，我加了一道 `validJson()`：

```kotlin
private fun validJson(s: String): Boolean =
    runCatching { Http.json.decodeFromString<JsonElement>(s) }.isSuccess
```

而你给的索引原文**不是严格 JSON**：

```json
"level": "0"
"lyrics_ttml": ''
```

`level` 后面**漏逗号**、`lyrics_ttml` 是**单引号空串**。kotlinx 即使开了 `isLenient = true` 也**不接受漏逗号**（isLenient 只放宽引号、尾逗号、未加引号的键）。于是：

```
fetchIndex() 拿到 HTML 源码
  → extractIndexJson 截出 JSON
  → validJson() 严格解析失败
  → 返回 null
  → refreshInsertLib() 走「拉不到新索引」分支
  → 沿用空的旧索引
  → 0 条，永远插不进去
```

讽刺的是 `parse()` 里的 `repairJson()` **本来就能补逗号、把单引号转成双引号**——但原文在第一道门就被丢了，根本走不到修复那一步。26.12.36 的说明里我还写了「等效验证通过」，那用的是严格 JSON，没覆盖你给的真实示例，是我的验证漏了。

## 改了什么

**① 取回原文，不再在提取层做严格校验**

- `fetchIndex()` 只负责：去 BOM / HTML 实体还原（`&quot;` `&#39;` `&lt;` `&amp;`…）→ 定位边界 → 用**结构信号**（`songName` / `playLinks` / `audioQuality` / `lyrics_ttml` / `songs`… 任一）排除 404 与 HTML 错误页 → **原样返回**。
- 合法性与修复全部交给 `parse()` 的 `repairJson()`：单引号、漏逗号、尾逗号、BOM 都在这里补。
- **不剥任何标签**：`lyrics_ttml` 里的 `<span begin="…">` 必须完整保留。

**② 边界从「第一个平衡结束」改成「全部有效顶层段」**

旧写法只截到第一个顶层对象，离线曲库若是 NDJSON（多首歌逐行）会把后面几首全丢。新增 `topLevelSegments()` 扫出所有顶层 JSON 值，只保留到最后一段仍含索引结构键的位置；HTML 尾部脚本段（`var x={a:1}`）不含这些键，自动排除。`parse()` 新增 `parseRoots()` / `splitTopLevelJson()`：整体解析优先，失败再逐段修复解析。

**③ 离线判定不再挡住刷新**

`index.html` 是静态文件，与 API 线路无关。以前 `autoInsertLib()` 里 `if (insertBusy || offline) return`，而门户 WiFi / `VALIDATED` 迟到会被 `isOnline()` 误判离线 → 索引一次都不拉；`load()` 里又只在 `if (online)` 分支调它。现在：

- 去掉 `offline` 早退；`autoInsertLib()` 移出 `if (online)`，每次启动 / 每次 `load` 都试一次，没网就是 8s 超时静默失败；
- `InsertLib.ensure()` 零请求照常先执行，旧索引立刻进曲库；
- 离线时跳过「按 albumId/artistId 在线补全」，但**落盘与插入照常完成**。

**④ 全链路可观测（这次不再靠猜）**

开发者模式打开「输出网络日志」后，会写：

```
离线曲库索引 HTTP 200 12345 字节 https://cloud.iobit.de5.net/…/index.html
离线曲库索引提取：12300 字符 预览={"id": "lyfs", "songName": "六月", …
离线曲库：拿到 12300 字符，解析出 1 条
离线曲库：已落盘 12300 字符 / 1 条，曲库共 856 首
```

请求失败会写 `离线曲库索引请求异常：SocketTimeoutException …` 或 `沿用旧索引 0 条`。**装完重开一次，把这几行贴给我就能确定断在哪**（是 403、超时、还是解析 0 条），不用再一轮轮猜。

## 等效验证

| 响应形态 | 26.12.36 | 26.12.37 |
|---|---|---|
| 你给的真实示例（缺逗号 + 单引号） | 严格解析失败 → null | **1 条** ✅ |
| 纯文本严格 JSON | ✅ | ✅ |
| `<pre>` 外壳 + 尾部脚本 | 多截尾部 `}` | 精确截到 JSON ✅ |
| HTML 实体转义 / BOM | ❌ | ✅ |
| NDJSON 两首 / 多对象连排 | 只留 1 首 | **2 首** ✅ |
| JSON 数组 / `{"songs":[...]}` / 按 id map | ✅ | ✅ |
| HTML 404 页 / 空响应 | null | null ✅ |

## 说明

- 你附的 `index.html` 文档解析服务仍报「请求失败」，我这边直接 curl 该域返回 **403 `No policy rule matched the request`**（沙盒出口策略），**没能读到真实索引、未做实机插入验收**，以 CI 编译＋签名校验为准。
- 如果日志显示 `HTTP 403`，说明这个地址在设备网络也需要特定来源/鉴权，请把浏览器里能打开时的完整响应源码（或前 500 字符）贴我，我按真实内容适配。
- 日志预览只截取前 120 字符、不含任何 Cookie；索引本身也不含凭据。
- 26.12.36 的单一 `index.html` 来源、26.12.35 的线路解耦、26.12.34 的整首预缓存，以及更早改动全部保留。
