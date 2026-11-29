# GoMusic 26.11.98

## 修正上一版理解偏差：元信息合并进 FLAC 本身，交付只有一个文件

26.11.96/97 把「meta 元信息」做成了 `歌曲信息/*.json` sidecar + 封面 webp + `.lrc`/`.yrc`，26.11.97 还只对 MP3 写了 ID3。这版按你的要求**全部塞进音频文件自身**，且以 **FLAC 原生标签**为主：`Download/GoMusic/音乐/` 里每首歌只产生**一个** `.flac`（或其它真实容器），拷走这一个文件，别的播放器也认。

### FLAC 里写什么

按 FLAC 规范重建文件头 METADATA_BLOCK（音频帧原样拷贝，不重编码）：

- 保留 `STREAMINFO`（必须第一块），丢弃旧的 VORBIS_COMMENT / PICTURE / PADDING / SEEKTABLE，重建：
  - `VORBIS_COMMENT`：`TITLE`、`ARTIST`、`ALBUMARTIST`、`ALBUM`、`DATE`、`GENRE`、`TRACKNUMBER`、`LYRICS` / `UNSYNCEDLYRICS`（纯文本歌词）、`SYNCEDLYRICS` / `GOMUSIC_LRC`（带时间轴 LRC）、`YRC`（逐字原文）、`NM_ID`、`SSID`、`QUALITY`、完整 `GOMUSIC_META` JSON、译文 `GOMUSIC_TRANS`、封面的 `METADATA_BLOCK_PICTURE` base64
  - `PICTURE`：type=3 前置封面，mime 用 `image/jpeg` / `image/png`（不写 webp，保证第三方播放器识别）；webp/gif 原图会先解码压成 JPEG
  - 末尾 4KB `PADDING`，方便后续补译文时重写标签
- 这些是 FLAC 标准字段，foobar2000 / VLC / Poweramp / 多数音乐播放器直接读得到**歌名、歌手、专辑、歌词、封面**；`GOMUSIC_*` 自定义字段被忽略但不影响。
- MP3 仍写 ID3v2.4（`TIT2/TPE1/TALB/USLT/APIC` + `TXXX`），并补上 `GOMUSIC_META` / `GOMUSIC_TRANS` 自包含。

### 真·单文件

- 下载流程改为：音频先落到 App 私有临时文件 → 按魔数识别真实容器（`fLaC` / `ID3` / `ftyp` / `OggS`，不再靠 URL 扩展名猜）→ 取封面与 yrc/lrc → 把全部 meta 写进这个文件 → 再以正确扩展名**一次性**写入公共下载目录。
- **不再生成** `封面/*.webp`、`歌词/*.lrc/.yrc`、`歌曲信息/*.json`、`翻译/*.trans.json`、私有 `localmeta_*.json`（下载歌曲）。旧记录仍可读取、删除时照常清理。
- 译文也不再另存文件：`ensureTranslated` 通过 `SongTags.updateInline()` 改写同一个音频文件的 `GOMUSIC_TRANS`，保留原 PICTURE 封面。
- 完整 `DownloadMeta` 同时存一份在 App 的下载索引里（`DownloadRecord.metaInline`），容器不支持内嵌时兜底；这只是数据库记录，不是交付文件。
- 列表封面缩略图放 App 私有 `filesDir/covers/`，清掉可从 FLAC 里的 PICTURE 自动重建，不随交付、不占下载目录。

### 播放读回来

- `SongTags.read()` 先解析 FLAC VORBIS_COMMENT + PICTURE（独立 PICTURE 块缺失时从 `METADATA_BLOCK_PICTURE` 的 Base64 兜底还原封面），再 ID3，再系统 `MediaMetadataRetriever` 兜底；歌词优先读 `GOMUSIC_LRC` / `SYNCEDLYRICS` 保住时间轴。
- 离线首页 / 歌单列表、`onItem()` 歌词、`localLyrics()`、`readTrans()` 统一从**这一个音频文件**读：yrc 逐字原文优先喂逐字模型，其次 lrc，译文从 `GOMUSIC_TRANS` 读，标题/歌手/专辑/网易云 id 与通知栏、锁屏同源。
- 26.11.97 的档位修复、真实离线模式（无网自动进 / 恢复退出 / 首页只列已下载 / 歌单全显示 / 其余页刷新）全部保留。

## 说明与限制
`mapi.myocd.de5.net` 在沙盒返回 403，本次**未做实机联网 / 画面验收**，以 CI 编译＋签名校验为准。内嵌只覆盖 **FLAC 与 MP3**：若无损档位实际返回 M4A/OGG，不改容器（避免弄坏文件），信息完整留在 App 索引里，但第三方播放器看不到自定义字段。重建 FLAC metadata 会丢弃原 SEEKTABLE，个别播放器首次 seek 会重新扫描。译文回写优先用 `ContentResolver.openOutputStream(uri, "wt")` 截断重写同一文件（失败回退 `"w"`），失败时音频不受影响、译文留内存缓存。内嵌封面是原图 JPEG/PNG，不再转 WebP（兼容性优先）。旧版下载记录的新字段都带默认值，可正常反序列化。

附带资源（25 张封面图与 4 个接口链接）解析全部失败，未用于本次改动。
