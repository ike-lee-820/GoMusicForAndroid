# GoMusic 26.12.45

versionCode 249 / versionName `26.12.45`。**修复搜索 / 播放歌曲闪退**。

## ① 搜索闪退：LazyRow / LazyColumn 的重复 key

`PlaylistRow` 里综合页的歌单横排用的是：

```kotlin
items(list.take(12), key = { "pl${it.nmId}" }) { ... }
```

搜索歌单接口经常返回多个 `nmId = 0`（或重复 id）的条目，于是多个 item 拿到同一个 `"pl0"` key，Compose 直接抛 `IllegalArgumentException: Key "pl0" was already used` —— **整页闪退**。歌曲列表用 `key = { it.ssid }` 同理：只要两路结果叠出重复 ssid 就崩；最近搜索列表从旧 SharedPreferences 读出来的记录也可能带重复 key。

**改法**：

- 歌单横排、综合页「歌曲」、歌曲分类页全部改 `itemsIndexed`，用**位置**作唯一 key；歌曲列表先 `distinctBy { it.ssid }`，最近搜索先 `distinctBy { it.key }`。
- `playSong` / `openGroup` 里 `recordRecentSong`、`playSongs`、`openPlayer`、`recordRecentGroup`、`openNmGroup` 各自 `runCatching`，单次失败不再让进程崩。
- `mergeSearchGroups` 的循环内局部函数 `score` 提为成员 `groupScore`；聚合整体包 `runCatching`，异常退回原列表。
- `groupsFromSongs` 与 `fillGroupId` 里用插入索引补 albumId / artistId 的调用全部包 `runCatching`。
- 三处 `putAggregateCache(k, aggregate!!)` 改成赋值前的局部值，杜绝并发回调把 `aggregate` 置 null 时的 NPE。

## ② 播放闪退：并行音频源的数组与竞态

26.12.44 把等待单位细化到 64 KiB 片，但 `sliceLatches = Array(sliceTotal)` **没有上限**：服务端返回畸形或超大 `Content-Range` 时，`sliceTotal` 可能是天文数字，直接 OOM 或 `NegativeArraySizeException`。

另一个是竞态：`close()` 会把 `sliceLatches` 换成 `emptyArray()`、`sliceState` 换成长度 0 的新数组；正在执行的 `read()` 在 `idx >= sliceState.length()` 检查通过之后、取 `sliceLatches[idx]` 之前被切歌打断，就抛 `ArrayIndexOutOfBoundsException` —— **切歌/退出播放时闪退**。

**改法**：

- 体积上限 **1 GiB**、片数上限 **16384**（= 512 段 × 32 片）；`Content-Length` 超限 / 非法 / 探测失败一律退回单连接，绝不硬开数组。片数组恒覆盖整个文件，不会出现 read 越界。
- 整个并行准备过程（建数组、建临时文件、起线程池）包 `try/catch`；任何异常先 `resetParallel()` 清干净资源，再 `openDelegate()` 回原单连接实现。`buildHeaders` 的 header 异常也单独兜底。
- `read()` 开头先 `if (closed) return C.RESULT_END_OF_INPUT`，随后 `sliceLatches` / `sliceState` / 索引全部用**局部快照**；`markSlice`、`close()` 同样用快照。close 之后再没有任何路径能碰到被换掉的数组。
- 保持 26.12.44 的 64 KiB 起播放行、乱序逐字节一致、片失败单连接续读等特性不变。

## ③ 半首缓存被当成完整文件

`PreCache.cacheWhole` 原来把 `ds.read()` 返回的 `-1` 一律当作「整首读到 EOF」，于是播放器被关闭 / 切歌时读到的 -1 也会让 `part.renameTo(raw)` —— 半首歌被当成完整文件交给「边听边缓存」打标签落盘，后续播放解码出错甚至崩溃。现在记下 `ds.open(spec)` 声明的总长，只有 `total >= expected` 才标完成，否则删掉 `.part`。

## ④ 播放链路其它兜底

- `toItem` / `updateQuality` 拼 `gomusic:///<ssid>?q=…&nl=…` 时改用 `Uri.encode`，特殊字符不再破坏 query、`getQueryParameter` 不再返回 null。
- `playSongs` 的 `setMediaItems / prepare / play` 包 `runCatching`，MediaController 刚被释放 / 会话重建时不再闪退。
- 播放解析 resolver 里 `InsertLib.ensure`、`LocalLib.audioUri`、`InsertLib.playUrlWithLevel` 全部包 `runCatching`，索引解析异常不影响取地址。

## 等效验证

| 场景 | 结果 |
|---|---|
| `Content-Length` 为 0 / 负数 / 2⁶² / 超 1 GiB | 一律退回单连接，不开数组 ✅ |
| 512KB / 50MB / 900MB / 1GiB | 8 / 800 / 14400 / 16384 片，片数组 ≤ 16384 且覆盖全长 ✅ |
| close 后对 idx 0 / 50 / 99 / 100 / 999 继续 read | 全部返回 -1，无越界 ✅ |
| 3 个 `nmId=0` 的歌单：旧 key `pl0` 重复 → CRASH | 位置 key → OK ✅ |
| 重复 ssid 的歌曲列表：旧 → CRASH | 去重 + 位置 key → OK ✅ |
| 搜索聚合遇到异常输入 | 退回原列表，页面不崩 ✅ |
| 只读到 3MB / 声明 10MB 就关闭 | 不 rename，坏文件不落盘 ✅ |
| ssid / 档位含 `& # ?` | URI 编码后 query 结构完整 ✅ |

## 说明

- 1 GiB 上限只影响**是否启用并发分段**，超限走 26.12.42 之前的单连接 `DefaultHttpDataSource`，仍能正常播放，只是不并发。
- 位置 key 会让列表重排时少一点动画，但搜索结果本来就随关键词整批替换；换来的是不会再因重复 key 崩页。
- 沙盒直连该域仍 403，**未做实机播放 / 画面验收**，以 CI 编译＋签名校验为准；若仍有闪退，请把开发者日志或崩溃堆栈贴回来继续定位。
- 26.12.44（起播不等整段缓存、同名歌手/专辑卡合并）及更早改动全部保留。
