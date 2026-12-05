# GoMusic 26.12.24

修「**本地音乐元信息内嵌歌词（如 LRC）无法处理**」：文件里写好的带时间戳歌词读不出来、或读了也不滚动。versionCode 228 / versionName `26.12.24`。基线 26.12.23。

## 根因是四层叠在一起

1. **资料库扫描出来的歌没有 `DownloadRecord`，容器标签层被整个跳过。**
   `tagLyrics()` 第 4 层（读 Vorbis / ID3 / MP4 / APE 头尾标签）写着 `if (lrc.isBlank() && rec != null && rec.audio.isNotBlank())`，`localLyrics()` 也是 `downloads.firstOrNull { ... } ?: return ""`。设备本地歌 `rec` 恒为 null，于是文件里明明嵌着 `LYRICS=[00:12.00]…`，播放器拿到的是空字符串。
2. **`MediaMetadataRetriever` 一失败就早退。** `LocalAudio.songOf()` 用 `setDataSource(Context, Uri)`，部分 ROM 对 `file://` / `content://` 会抛异常，旧版直接 `return null` —— 扫描阶段连 `TagLyrics.best()` 都不会执行。更糟的是 `LocalLibrary` 在 `base == null` 时退回 `"dev:" + ref.hashCode()` 生成**另一个 ssid**，而歌词缓存是按 `LocalAudio.ssidOf(uri)` 写的，播放时按新 id 找 `devlyric` 永远 miss，缓存等于白写。
3. **OGG 找错了 header。** Vorbis 歌词在 `\x03vorbis`（comment header）里，旧代码找的是 `\x01vorbis`（identification header），把采样率等字节当成 vendor string 长度，解析直接判空。
4. **读取窗口与 key 太窄。** `HEAD_LIMIT` 只有 1.5MB，带 2MB 前置封面的 ID3v2 会把后面的 `USLT` 截掉；`LYRIC_KEYS` 是精确匹配，WMA 的 `WM/Lyrics`、`LYRICS:ENG`、MP4 的 `----:com.apple.iTunes:LYRICS`、`ROMALRC` / `YTLRC` 等全不认。

另外，同名 `.lrc` 若是无时间戳纯文本，旧版直接缓存，`parseLrc` 解不出任何行，看起来也像「没有歌词」。

## 修复

**播放链路（核心）**

- 新增 `audioRefOf(id)`：从快照 / 当前曲库 / 播放队列 / 资料库列表 / 下载记录里找到 `audioUri`，`fileOf(ref)` 给出可直接读的 `File`。`tagLyrics()` 的容器层**去掉 `rec != null` 守卫**，对任何歌都读一次，并把主 LRC / 逐字 YRC / 罗马音 / 译文四轨并进六轨模型；`localLyrics()` 同样不再要求下载记录。
- 设备本地播放分支先把内嵌六轨读成 `embedded` 当保底：在线逐字歌词、`localMeta` 补齐仍按原优先级覆盖，但覆盖后若为空会**回退内嵌 LRC**；连在线模型都没有时用 `LyricRaw` 退化成行级逐字模型，歌词照样按时间轴滚动，不会掉回「暂无歌词」。离线分支同样受益（`tagLyrics` 现在会读容器）。

**统一读取入口 `LocalAudio.cacheEmbedded()`**

六轨（`TagLyrics.all`）→ 同名 `.lrc`（UTF-8 / BOM / GBK）→ `LyricNormalize` 归一化 → 无时间戳纯文本补递增时间轴 → 写进**稳定 ssid** 的私有缓存。`loadLyric()` / `loadTracks()` 都走它，重试、离线、切歌回来看同一份缓存。

**扫描链路**

- `LocalAudio.songOf()` 三级兜底：`setDataSource(Context, Uri)` → 直接路径 `setDataSource(file.absolutePath)` → `uri.path`；**即使解码器完全读不了 Meta 也返回文件名兜底的 Song**，歌词解析与 Meta 解码解耦。
- 新增 `withLyrics` 开关：资料库全盘扫描传 `false`，上千首歌不会每首重读一遍标签（播放时按需读一次并缓存）；系统「打开方式」送进来的单曲仍为 `true`。
- `LocalLibrary` 的 ssid 统一用 `LocalAudio.stableSsid(uri)`，不再用 hashCode fallback，缓存与播放 id 从此一致。

**`TagLyrics` 解析增强**

- 头 / 尾窗口 1.5MB / 512KB → **8MB / 2MB**；`content://` 在 `openAssetFileDescriptor` 失败时退回 `openInputStream` 顺序读头尾。
- **Ogg 改找 `\x03vorbis`**（兼容 `OpusTags`），旧 identification 写法仍作二次尝试。
- 新增 `lyricTrack()` 归一化判断 22 种 key：`WM/Lyrics`、`LYRICS:ENG`、`LYRICS-JPN`、`©lyr`、`USLT` / `SYLT`、`----:…:LYRICS`、`GOMUSIC_LRC`、`YRC` / `YROMALRC` / `ROMALRC` / `YTLRC` / `TLYRIC` 等，并按主歌词 / 逐字 / 罗马音 / 译文分轨。
- 新增 **ASF（WMA）`WM/Lyrics`** 的 UTF-16LE 值解析、MP4 自由格式歌词支持；`TagLyric` 多带 `track` 与 `rawText`，YRC 逐字原文不会被 `toLrc` 抹掉。
- 新增 `all()`（收齐六轨）与 `read(ctx, audioRef, file)`（给没有下载记录的歌用）。

`LyricNormalize` 与 `parseLrc` 未改：已验证普通 LRC（2 位 / 3 位小数、冒号帧）不被误判成 JSON、不会被补假时间轴，制作信息 JSON 仍被挡掉。

## 说明与保留

- 你附的文档解析服务仍报「请求失败」，沙盒直连 `index.json` 返回 **403**，本地 Gradle 分发同样 403 —— 本次**未做实机联网 / 画面 / 听感验收**，以 CI 编译＋签名校验为准。
- WMA / APE 能否**播放**取决于设备是否带对应解码器；扫描、读内嵌歌词、分类不受影响。
- 在线逐字歌词仍优先于本地内嵌 LRC（时间轴更准），但内嵌词现在是可靠兜底，不会再被覆盖成空；离线一个网络请求都不发。
- 插入曲库完全无感、24/32bit 直出不降幅、网易云音质标签原样、歌单强同步、歌词弹簧动画、资料库全盘扫描等 26.12.23 及更早改动全部保留。

等效验证 10 组：22 种容器歌词 key 判定、FLAC Vorbis Comment 六轨、ID3v2 USLT + 2MB 前置封面（8MB 窗口）、OGG `\x01`→`\x03` 对比、APEv2 / MP4 ©lyr / ASF `WM/Lyrics`、LRC 归一化与 `parseLrc` 三种时间戳、链路守卫 14 项、ssid 一致性、早期改动未动、6 文件括号平衡。
