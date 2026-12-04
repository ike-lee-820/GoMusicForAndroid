# GoMusic 26.12.10

基于 26.12.9。只修一件事：**本地音乐歌词解析错误** —— 截图里整段 `{"t":0,"c":[{"tx":"作词: "}…]}` 以大字铺满歌词页。versionCode 214 / versionName `26.12.10`。

## 根因

那段 JSON 不是坏歌词，而是**网易云 YRC 逐字歌词开头的制作信息行**（`t` 时间、`c` 字数组、`tx` 文字、`li` 链接，内容是「作词: 黄伟文」）。本地 / 设备音频的容器标签、同名 `.lrc`、下载 meta 或某些接口返回里都可能带着它：

1. `TagLyrics` / `LocalAudio` 读到的文本没有 `[mm:ss]` 时间戳 → 被当成「纯文本歌词」；
2. `ensureTimed()` 给整段 JSON 补一个 `[00:00.00]` 时间轴；
3. `lyricLines()` 与 `WordLyricParser.parse(lrc=…)` 都把它当成**一句歌词**；
4. 歌词页用大字渲染这一行 → 满屏 JSON，自动换行，还挡住真正歌词。

`parseYrc()` 其实能解析这种 `{...}` 行（标 `meta=true` 静态展示），但这条文本走的是 LRC/纯文本链路，根本没进逐字解析器；而整体写成 JSON 数组、或 `c` 里是纯字符串时，`parseYrc` 又会解析出 0 行。

## 现在怎么处理

新增 `LyricNormalize`，所有歌词来源统一先归一化：

- **整体 JSON 判定**用「能不能解析成 JsonObject / JsonArray」，不再靠全文有没有 `[mm:ss]` —— `/lyric/new` 响应里的 `lrc` 字段自带时间戳，旧判定会把整份响应误杀；
- **yrc 原文**（首行制作信息 JSON + 后续 `[起,时长](字…)` 逐字行）逐行解析成标准 LRC，制作信息行不进滚动歌词；
- **`/lyric/new` 完整响应 / `GOMUSIC_META`** 按 `yrc → lrc → lyric` 逐个抽字段，取第一个能归一化出正文的；只有制作信息、没有正文时判为「没有歌词」；
- **识别不出的 JSON 一律丢弃**，绝不原样当歌词显示；
- 普通 LRC 与纯文本歌词原样保留，只把混进来的 JSON 行 / YRC 逐字行过滤掉。

`WordLyricParser.parseYrc` 同步增强：支持整个 yrc 写成一个 JSON 数组、`c` 元素为纯字符串；`meta` 改为按内容判定（只有「作词/作曲/编曲/制作人…」才标制作信息），普通 JSON 歌词行照样进正文。

## 全链路接线

- `TagLyrics`：候选先归一化再补时间轴，新增识别 `GOMUSIC_LRC` / `YRC` 标签（低优先级，标准 `SYNCEDLYRICS` 仍优先），坏候选直接丢；
- `LocalAudio`：同名 `.lrc`、容器标签读到的歌词都归一化后才缓存；旧版已缓存的 JSON 坏数据播放时自动删除并重读；
- `MainViewModel`：`tagLyrics()` 多层兜底、`ensureTimed()`、`installWordLyric()`、`localLyrics()`、译文缓存，以及 `onItem` 的设备本地 / 离线 / 网易云在线 / 兜底四个分支全部归一化；
- `Data.parseLrc` / `lyricLines`：显示层最后一道防线，结构化行不进列表也不进逐字模型；
- 在线 `/lyric`、`/lyric/new` 的返回文本与**下载写进 FLAC/ID3 的 `LYRICS`/`SYNCEDLYRICS`** 写入前都归一化（`YRC` 字段仍保留逐字原文给逐字模型）。

设备本地歌曲若标签里只有制作信息、没有正文，归一化后为空，正好触发原有的「按歌名+歌手查网易云 id → 在线取词」；离线时显示「暂无歌词」，不再拿 JSON 充数。

等效解析脚本做了 8 条闭环验证：截图里的制作信息 JSON、yrc 原文、yrc 整体 JSON 数组、`/lyric/new` 完整响应、`GOMUSIC_META`、普通 LRC 混一行 JSON 等，输出都不含 JSON，普通 LRC / 纯文本歌词无损。

## 说明与限制

`mapi.myocd.de5.net` 在沙盒仍返回 403，附带的接口与图片地址同样无法解析，本次**未做实机联网 / 画面验收**，以 CI 编译＋签名校验为准。已缓存坏歌词的本地文件在下次播放时自动重读，无需手动清缓存；第三方播放器按各自方式读标签，本 App 写入的仍是标准 LRC。26.12.9 及更早的全部改动保留。
