# GoMusic 26.11.99

## 修掉「离线模式无法解析下载歌曲的歌词」

### 根因：离线判断排在在线分支之后，那段离线代码根本到不了

`onItem()` 里分支顺序是 `设备本地音频 → isNetease(id) 在线分支 → if (offline) → 非网易云兜底`。下载的歌 ssid 基本都是 `nm_xxx`，所以离线时**先命中网易云在线分支**：

- `Prefetcher.warmLyric(nid)` / `Netease.lyric(nid)` 照常发请求，没网时走重试 + 退避；
- 整段包在 `withTimeoutOrNull(8_000L)` 里，超时直接返回 `""`；
- 而本地兜底 `if (x.isBlank()) x = localLyrics(id)` 写在这个超时块**内部、网络请求之后** —— 超时后连它都执行不到；
- 结果 `lyricLines("")` 得到空列表，界面就是「无法解析歌词」。后面那段「离线模式：直接读本地歌词」是死代码。

同时 `tagLyrics()` 只读 FLAC/ID3 标签，可 26.11.98 单文件化后还有几类情况拿不到词：M4A/OGG 音源没内嵌标签（信息只在下载索引 `metaInline` 里）、标签写入失败、旧版记录只有 `.lrc`/`.yrc` sidecar、标签被别的工具重写过。

### ① 离线优先，一个包都不发

把统一的离线处理**提到所有在线分支之前**（`if (count)` 之后、`设备本地` / `isNetease` 之前）：直接 `updateCover` → `loadLocalTransIfNeeded` → `downloadedQualities` → 从本地读歌词并 `installWordLyric`，然后 `return`。离线时不再碰 `Netease.*`、`Prefetcher.*` 任何一个接口，也没有 8 秒超时吞掉兜底的问题。设备本地分支里「按歌名在线查网易云 id / 在线补歌词」也加了 `!offline` 防护。

### ② 歌词改多层兜底

`tagLyrics()` 从「只读文件标签」改成依次尝试：

1. **单个音频文件内嵌标签**（FLAC `VORBIS_COMMENT` / MP3 `ID3v2.4`）：`GOMUSIC_LRC` / `SYNCEDLYRICS` 带时间轴 LRC、`YRC` 逐字原文
2. **下载索引内联 `DownloadMeta`**（`readMeta()` 覆盖 `metaInline`、旧 `meta.json`、私有 `localmeta`）：M4A/OGG、标签写入失败时全靠这层
3. **旧版 sidecar** `rec.lyric` / `rec.yrc`：老下载记录照常能读
4. **容器头尾通用标签** `TagLyrics.best()`：别的工具写进去的 Vorbis/ID3/MP4/APE 歌词
5. **只有 yrc 没有 lrc** 时用逐字模型 `toLrc()` 反推出可解析的 LRC
6. **纯文本歌词补时间轴**（每句 5 秒）：避免「有词但不会滚动、看起来没解析」

`localLyrics()` 同步走这条链，在线播放的本地兜底也一起受益。

### ③ 别复用在线失败留下的空结果

`load()` 进入离线时清掉 `lyricJob` / `lyric` / `wordLyric` / `lyricSsid` / `lyricLoadingFor`。否则在线加载超时曾把 `lyricSsid = id` 写成空结果，切回同一首歌时 `onItem` 顶部的 `id == lyricSsid` 会直接复用那份空歌词。

### ④ 译文读回也补齐

`LocalLib.readTrans()` 在音频标签里没有 `GOMUSIC_TRANS` 时，回退到 `readMeta()` 的 `trans`（即 `metaInline`），M4A/OGG 或标签改写失败的歌也能显示译文。


### ⑤ 验证
用等效解析脚本做了「写入 → 读回」闭环：单文件 FLAC 的 `VORBIS_COMMENT` 能读回 3 行带时间轴 LRC + 逐字 yrc + 3 行译文；标签读不到时 `metaInline` 兜底同样得到 3 行；纯文本补时间轴后也能解析成 3 行。软件解析链路本身无问题，故障只在离线分支被在线分支抢先并超时吞掉。

## 保留
26.11.98 的 FLAC 单文件交付（VORBIS_COMMENT + PICTURE，第三方播放器认歌名/歌手/专辑/歌词/封面）、26.11.97 的档位修复与离线页面分工（无网自动进 / 恢复退出 / 首页只列已下载 / 歌单全显示 / 其余页刷新）全部不变。

## 说明与限制
`mapi.myocd.de5.net` 在沙盒返回 403，本次**未做实机联网 / 画面验收**，以 CI 编译＋签名校验为准。离线歌词完全依赖下载时写入的信息：26.11.96 之前下载的歌若既无内嵌标签、又无 `metaInline`、也无 sidecar，仍会没有歌词，需重新下载一次。纯文本补的时间轴是估算值（每句 5 秒），只保证能滚动显示，不等同原曲时间。逐字模型反推的 LRC 以 yrc 原文为准。
