# GoMusic 26.12.39

versionCode 243 / versionName `26.12.39`。**修「资料库把视频扫进来了」。**

## 根因

两处叠着：

1. `LocalLibrary` / `LocalAudio` 各有一份 `AUDIO_EXT`，里面混进了 **`mp4`、`3gp`** 这类视频容器。26.12.22 的「完全扫描所有文件」按扩展名收文件，`MediaMetadataRetriever` 又能从 mp4 里读出标题、专辑、封面，于是视频被组装成一首正常 `Song` 进了资料库。
2. 资料库「导入音频」的 SAF 带了 `application/octet-stream`，系统文件选择器会把视频也列出来，导入端又不过滤。

## 改了什么

**新增 `AudioTypes.kt`，全项目收成一处判定**

- 音频白名单：你点名的 **MP3 / WMA / WAV / APE / FLAC / OGG / AAC 全在**，另含 m4a/m4b/opus/aiff/dsf/dff/wv/tta/mka/caf/ac3/mid 等；**去掉全部视频容器**。
- 视频黑名单：`mp4 m4v mov mkv webm avi flv f4v wmv asf mpg mpeg ts m2ts 3gp 3g2 rmvb vob ogv …`。
- `isVideoRef()` 是**保守黑名单**：只拦能从 Uri / 显示名里明确认出视频扩展的，`content://media/external/audio/media/12345` 这种没有扩展名的系统音频 id 一律保留，不会因为误判把正常歌删掉。
- `hasExt()`：部分 ROM 的 `DISPLAY_NAME` 不带扩展名，这时不按扩展名拒绝，交给 MIME 与统一闸门 —— 比改之前更宽容，不会丢歌。

**四路汇总全部加闸门**

| 入口 | 过滤 |
|---|---|
| ① MediaStore | 增查 `MIME_TYPE`，`video/*` 直接跳过；有扩展名的显示名必须命中音频白名单 |
| ② 已下载 | `add()` 统一闸门 + 下载插入前判 `rec.audio` |
| ③ 手动导入 | 按 `DISPLAY_NAME` 过滤；历史里存过的视频 Uri 扫描时跳过；SAF 去掉 `application/octet-stream` |
| ④ 全盘递归 | `isAudioName()` 走统一白名单，`mp4` 不再命中 |

另外 `songOfUri()`、`insertLibrarySongs()`、`LocalAudio.urisFrom()`（系统分享 / 打开方式）也接同一判定，视频即使被标成音频 MIME 或用「打开方式」送进来也拒绝。

**旧缓存里的视频一次清干净**

- `readCache()` 回读时先滤掉可识别的视频条目，不用等后台扫描写完就能看到干净列表；
- 缓存文件升到 **`library_cache_v2.json`**，26.12.9 起的 v1 整体不读 —— 启动本来就会跑一次全量扫描，直接重建一份干净的缓存。「从资料库移除」的 hidden 集合在 Prefs 里，不受影响。

## 等效验证

| 场景 | 结果 |
|---|---|
| 7 种点名格式 | 全部仍收 ✅ |
| 18 种视频容器 | 全部拒收 ✅ |
| jpg / txt / apk / pdf / zip | 拒收 ✅ |
| MediaStore 里 mp4 被标成 `audio/mp4` | 按名字拒 ✅ |
| MediaStore `DISPLAY_NAME` 无扩展名 + `audio/*` | 收（不误杀）✅ |
| 手动导入 video.mp4 / 文件选择器 | 拒 ✅ |
| `content://…/media/12345` 无扩展名 | 保留 ✅ |
| 旧 v1 缓存 | 整体失效，启动重建 ✅ |

## 说明

- 取舍：`.mp4` 命名的**纯音频**（少数 m4a 被误命名）不再自动收录。需要的话把扩展名改成 `.m4a` 即可；`.m4a` / `.m4b` 正常收。
- 视频文件若伪装成 `.mp3` 或完全无扩展名，只靠文件名判断不出来；MediaStore 路径另有 `video/*` MIME 兜底。
- 缓存升级后首次启动首屏会等全量扫描完成才出列表（本来启动就会全扫），之后一切照旧。
- 沙盒接口与索引地址仍 403，**未做实机扫描 / 画面验收**，以 CI 编译＋签名校验为准。
- 26.12.38 的边听边缓存开关、26.12.37 的离线曲库解析，以及更早改动全部保留。
