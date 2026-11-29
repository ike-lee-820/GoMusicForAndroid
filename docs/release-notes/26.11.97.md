# GoMusic 26.11.97

## ① 修掉「文件名音质 ≠ 实际音质」

根因在取地址链：`audioWithLevel(id, quality)` 里 `level` 为空时，代码无脑把 `quality` 过一遍 `nmLevelOfQuality()`，而这个函数只认 `lossless / high / normal`。下载弹窗选的是网易云档位 key（`exhigh`、`hires`、`jyeffect`…），到这儿一律掉到 `standard` —— 选「极高 320k」实际下到 128k，文件名却按所选/另一套标签写，于是档位对不上。

- `Netease.resolveAudioUrl()`：先判断传入的是不是完整档位 key（在 `NM_LEVELS` 里），是就从它开始降档；不是才按老键映射。播放侧传 `high/exhigh` 的既有路径仍兼容。
- 文件名一律带**实际拿到的档位**，且用与界面同一个 `qualityLabel()`（中文），不再只在「同歌已有别的音质」时才带后缀、后缀写英文 key。
- `qualityLabel()` 补齐 `standard / higher / exhigh` 的中文映射，下载记录、toast、文件名三处显示同源。
- 下载记录仍写服务端返回的真实档位（请求 lossless 降到 exhigh 就记 exhigh），不做冒充。

## ② 真·离线模式：没网自动进，恢复可退出

`MainViewModel` 注册 `ConnectivityManager` 默认网络回调，按 `activeNetwork + NET_CAPABILITY_INTERNET / VALIDATED` 判真实联网：

- 启动时、断网 `onLost`、能力变化 `onCapabilitiesChanged` 都会判定；没网自动进入离线，网络恢复自动退出并重新组装曲库（带 toast 提示）。
- 顶部离线条、设置页、错误页的按钮统一改成「刷新」→ `refreshOffline()`：网络已恢复就退出离线并重载，仍无网则保持离线。
- 离线时 `songs` 只由已下载记录组成；搜索、首页推荐位、翻页、歌单同步全部提前返回，不发任何网络请求。

**页面分工**：
- **首页**：只显示全部已下载歌曲（沿用离线专属列表，标题/歌手/专辑来自文件元数据）
- **歌单**：照常显示所有歌单，歌单里的歌名从快照 / 下载记录兜底，不因离线消失
- **歌曲 / 专辑 / 歌手**：显示「离线模式 · 刷新并重新检测网络」提示页，要恢复在线内容就点刷新（或等网络自动恢复）

## ③ 下载的音乐信息写进歌曲文件本身，播放时读回来

新增 `SongTags.kt`：下载完成后把 `DownloadMeta` 写进音频文件的 **ID3v2.4 标签**——

- 标准帧：`TIT2` 标题、`TPE1` 歌手、`TALB` 专辑、`USLT` 歌词、`APIC` 封面（统一标 `image/jpeg`，兼容第三方播放器）
- 自定义 `TXXX`：`NM_ID` 网易云 id、`SSID`、`QUALITY` 实际档位、`YRC` 逐字歌词原文
- 写入是流式前置/替换标签，临时文件完整生成后才覆盖原音频；失败不动音频文件，`meta.json` 与私有目录 sidecar 仍是完整兜底
- 只对 **URL 明确为 .mp3** 的文件写：无扩展名的 CDN 地址可能是 FLAC/M4A，往容器头塞 ID3 会弄坏文件，这种情况只留 sidecar

播放端：

- `LocalLib.songs(ctx, recs)` 优先用 `SongTags.read()` 读文件标签构造 `Song`，标题/歌手/专辑/网易云 id 与「播放时读到的元数据」同源；读不到再退回下载记录（带缓存，不反复读文件头）
- `onItem()` 的离线 / 非网易云分支新增 `tagLyrics()`：**yrc 逐字原文优先**，直接喂给 `WordLyric` 逐字模型；没有 yrc 才用 lrc，再退本地 .lrc 文件
- 队列 `MediaItem` 的 `MediaMetadata` 本来就带这些信息，离线播放通知栏/锁屏也是同一份

## 保留
26.11.96 的两段式下载弹窗、WebP 封面、sidecar meta、cloudsearch、一起听、电台、私信、歌单双向同步、旧曲库源站移除等全部不变。

## 说明与限制
`mapi.myocd.de5.net` 在沙盒返回 403，本次**未做实机联网 / 画面验收**，以 CI 编译＋签名校验为准。ID3 写入只覆盖 MP3；FLAC / M4A 仍靠 `meta.json` 与私有目录 sidecar（信息不丢，但换设备用别的播放器打开时看不到自定义字段）。联网判定以系统 `NetworkCapabilities` 为准， captive portal 这类「连上 WiFi 但未认证」的场景按传输类型兜底算在线，必要时手动刷新即可。`DownloadMeta` 新增 `tagsWritten` 带默认值，旧记录可正常反序列化。
