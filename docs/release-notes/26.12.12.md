# GoMusic 26.12.12

基于 26.12.11。只修一件事：**本地音乐没有罗马音，也没有逐字滚动**。versionCode 216 / versionName `26.12.12`。

## 根因：四轨歌词在下载那一刻就丢了

`/lyric/new` 其实一次返回六轨：`yrc`（逐字原文）、`lrc`（行级）、`ytlrc`/`yromalrc`（逐字版译文/罗马音）、`tlyric`/`romalrc`（通用译文/罗马音）。在线播放走 `WordLyricParser.fromNewLyric(o)`，六轨齐全，所以逐字扫光与罗马音都正常。

本地链路却只留了两轨：

1. `Netease.lyricRawNew()` 只返回 `yrc to lrc`；`Downloads.kt` 写 meta、FLAC VORBIS_COMMENT / ID3v2 TXXX 也只写 `YRC` / `GOMUSIC_LRC` / `LYRICS`。**罗马音与原版译文在下载时就被丢弃**；
2. `DownloadMeta` / `SongTags.TagInfo` 根本没有这四个字段；
3. `tagLyrics()` 只在 `yrc` 非空时 `WordLyricParser.parse(yrc=..., lrc=...)` —— 即便 yrc 在，也拿不到 `yromalrc`/`romalrc`，`hasRoman=false`；
4. 设备本地音频分支更彻底：**只有本地内嵌 LRC 为空**才用 nmId 在线补词，而且补的是 `lr.lrc` 文本。只要文件里有一份普通 LRC，`word` 就一直是 `null`，`installWordLyric` 退化成 `parse(lrc=...)` → `hasWordTiming=false`，只有「整行一个字组」，没有逐字时间轴。

结果：在线播网易云有逐字+罗马音，本地/离线播同一首歌只剩整行高亮。

## 现在怎么修

**六轨模型**：新增 `LyricRaw(yrc, lrc, ytlrc, yromalrc, tlyric, romalrc)`，`toWordLyric()` 直接喂给现有 `WordLyricParser.parse`；`Netease.lyricRawAll(id)` 一次取回六轨原文，旧 `lyricRawNew()` 委托它保持兼容。

**存得下**：`DownloadMeta` / `SongTags.TagInfo` 增四轨（有默认值，旧 JSON 照常反序列化）。FLAC VORBIS_COMMENT 与 ID3v2 TXXX 新增 `YTLRC` / `YROMALRC` / `TLYRIC` / `ROMALRC` 并读回；`GOMUSIC_META` 本就是完整 `DownloadMeta` 序列化，也自带四轨。下载时 `baseMeta` 收齐六轨，`SongTags.tagFile` 写进同一个音频文件 —— 拷到别的设备仍自包含。

**读得回**：`tagLyrics()` 改成六轨统一入口，按「文件内嵌标签 → 索引内联 meta / `localMeta` → 旧 sidecar → 容器头尾通用标签」逐层收齐；只要任一轨有内容就构造 `WordLyric`。**没有 yrc 时也不会丢罗马音**：`parseLrcAsWord` 退化成行级模型，`attach()` 仍按 600ms 容差把罗马音/译文贴到每一行。26.12.10 的 `LyricNormalize` 与 `ensureTimed` 继续兜底，JSON 不会混进来。

**设备本地音频也能逐字滚动**：有 nmId（已有 `localMeta` 或按歌名+歌手 `resolveSongId`）且在线时，直接取完整六轨构造 `WordLyric` 并把六轨写回 `localMeta`；之后**离线/无网**直接从 `localMeta` 还原，不再发请求。新接口失败退 `Prefetcher.warmLyric`，再退文件自带六轨，最后才是本地 LRC。取舍说明：逐字时间轴只有在线 YRC 才有，因此有 nmId 时以在线逐字为准，本地内嵌 LRC 兜底。

**旧下载文件**：本次之前下载的文件没有四轨。在线播一次（网易云在线分支）会把六轨补进 `localMeta`（按 ssid，不动下载索引），之后离线播放 `tagLyrics()` 就能还原；也可重新下载该文件，直接写进音频标签。

**分支统一**：在线分支在「只拿到老 /lyric、没有逐字/罗马音」时用本地六轨 `WordLyric` 顶上，不再掉回整行模型；离线分支与兜底分支自动受益于 `tagLyrics()` 改造。

**渲染层一行未改**：`w.hasWordTiming` 仍然决定逐字扫光与每帧刷新（`frameAt` / `drawBand`），`line.roman` 非空即显示，译文仍受「翻译歌词」开关控制。26.12.11 的每一句 +50ms 接力、26.12.8 的 smootherstep 收尾全部保留。

等效验证：旧两轨数据 → 逐字✅ 罗马音❌；新六轨 → 逐字✅ 罗马音✅ 译文✅；无 yrc 但有 `romalrc` → 逐字❌ 罗马音✅；仅 lrc → 两者皆❌。六轨 JSON 序列化/反序列化无损。

## 说明与限制

`mapi.myocd.de5.net` 在沙盒仍返回 403，附带的接口与图片地址同样无法解析，本次**未做实机联网 / 画面验收**，以 CI 编译＋签名校验为准。设备本地文件需要能解析出 nmId（按歌名+歌手在线查一次）并至少在线播一次，之后离线才保留逐字与罗马音；查不到 id 的纯本地文件、或接口本身不提供罗马音轨的歌曲，只能显示文件自带歌词。Live / 不同录音版本与在线 YRC 时间轴可能有偏差，这是「要逐字就得用在线逐字时间轴」的固有取舍。旧下载文件需在线播一次或重新下载才能补齐四轨。26.12.11 及更早的全部改动保留。
