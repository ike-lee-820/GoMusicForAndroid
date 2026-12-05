# GoMusic 26.12.22

两件事：**资料库真正能扫描本机全部音频**（拿所有文件访问权限、完全扫描所有文件），以及**继续修 24/32bit 直出后仍存在的炸音**。versionCode 226 / versionName `26.12.22`。

## ① 资料库为什么一直扫不到歌

两个硬伤叠着：

1. **Manifest 里根本没有读存储的权限**。没有 `READ_EXTERNAL_STORAGE`（6~12）/ `READ_MEDIA_AUDIO`（13+），`MediaStore.Audio.Media` 查询恒为空，`File` API 也读不到公共目录 —— 四路汇总里最大的一路直接废掉，界面只剩已下载 / 手动导入的几首。
2. **旧扫描不算「扫描」**：只遍历 Music / Download / Documents / Podcasts / Ringtones / Alarms 这 6 个固定目录，深度上限 6 层、最多 6000 个文件，外置 SD 卡、任意自建目录、深层目录全被漏掉。

### 权限：拿到「所有文件访问权限」

- Manifest 补齐 `READ_EXTERNAL_STORAGE (maxSdk 32)`、`READ_MEDIA_AUDIO`、`MANAGE_EXTERNAL_STORAGE`，并加 `requestLegacyExternalStorage="true"` 兼容 Android 10。
- 启动就申请音频读权限；进资料库页时，若还没拿到 `MANAGE_EXTERNAL_STORAGE`，**本会话自动跳一次系统「所有文件访问权限」设置页**（只弹一次，已授权不再弹），页面顶部另有一条 30dp 紧凑权限条可随时再点。
- 从系统设置回来立刻全盘重扫；首次拿到普通读权限、以及回前台发现权限从「无」变「有」，也会自动补一次全盘扫描 —— 不会出现「授权了但列表还是空的」。
- 新增 `StorageAccess.kt` 统一判定，权限文案已登记 7 语言词典，可实时切换。

### 完全扫描所有文件

- 扫描根改为：`/storage/emulated/0`、`/sdcard`、**`/storage` 下每一个卷**（外置 SD 卡通常是 `/storage/XXXX-XXXX`）、`getExternalFilesDirs()` 的全部卷、App 私有内外目录。不再有「6 个公共目录」白名单。
- 自己写逐目录递归，**取消 6 层深度与 6000 文件上限**；只保留 40 万条目 / 64 层的病态保护（软链环、百万级垃圾目录），正常设备完全达不到，不截断音频数量。每个目录单独 `try/catch`，某一卷没权限不影响其它卷。
- **七种格式全部识别**：MP3、WMA、WAV、APE、FLAC、OGG、AAC（大小写扩展名都可），另兼容 m4a / opus / aiff / dsf / wv / tta / mp2 / mka 等常见容器。
- 元信息四层兜底：容器标签（`SongTags.read`）→ 系统解析（`LocalAudio.songOf` / MediaMetadataRetriever）→ **直接路径 `setDataSource(file.absolutePath)`**（`file://` Uri 在部分 ROM 过不了解码器，WMA / APE / AAC / OGG 也常解不出内嵌标签）→ 文件名。封面同源，空值归「未知」。直接路径兜底只在容器标签 / 系统解析都缺失时才跑，不给上千首歌各开三次解码。
- 缓存策略保持 26.12.9：启动先读缓存立刻出列表，再全量扫描一次写 `library_cache_v1.json`；之后运行期间不自动重扫，只有手动「重新扫描」、下载完成、手动导入三种增量。删除 / 隐藏集合、批量加入歌单 / 播放列表 / 新建歌单全部不变。

## ② 炸音：不降幅、不降位深的第三条路

26.12.20 的 `PcmGuard` 把 float/24/32bit 统一限幅转 16-bit（你要求不能这样），26.12.21 删掉闸门直出后又仍然炸音。这版不动任何有效样本，只清链路：

- 新增 **`PcmDirectAudioProcessor`** 挂在音效链最前：
  - 32-bit float：**输出仍是 `ENCODING_PCM_FLOAT`**，位深、采样率、声道、每个有效样本的数值一个 bit 都不改 —— 包括超过 0 dBFS 的样本（1.7 / -2.3 原样保留）。只把 `NaN` / `±Infinity` 替换成 0，这些不是音频样本，写进 AudioTrack 会变成不确定的爆裂噪声。
  - 24 / 32-bit 整型：字节原样复制，不做任何位深转换。
  - 16-bit：返回 `NOT_SET` 旁路，均衡器与 3D 环绕照常工作。
  - 输出格式与输入**完全一致**，让 `DefaultAudioSink` 不再走内部那条 float→16bit 且**不 clamp** 的转换（超 0 dBFS 样本整数溢出 wrap，就是爆裂声的来源）。
- `buildAudioSink` 显式 `setEnableFloatOutput(true)`，不让设备偷偷把高位深降成整型。
- **禁用 audio offload**：offload 把 PCM 直接交给设备 DSP，对 192 kHz / 32-bit float 这类非标准规格支持极差，是「高位深一播就炸」最常见的来源。不同 media3 版本暴露的开关不同，用反射探测 `setEnableAudioOffload(false)` 与 `setAudioOffloadPreferences(AUDIO_OFFLOAD_MODE_DISABLED)` 两条候选，命中即用，编译期零依赖；普通音质走非 offload 路径没有损失。
- 96 MiB 高码率缓冲（20s/90s/5s/10s）保留，12.3 Mbps 源约 66 秒余量，不再因带宽估计偏低反复 underrun。

网易云音质标签、插入曲库的无感探测与全部早期改动一律不动。

## 说明与取舍

- 你附的文档解析服务仍报「请求失败」，沙盒直连 `index.json` 返回 **403**，本地 Gradle 分发同样 403 —— 本次**未做实机联网 / 画面 / 听感验收**，以 CI 编译＋签名校验为准。
- `MANAGE_EXTERNAL_STORAGE` 是系统敏感权限，**必须由用户在系统设置里手动打开**，App 只能引导；Android 11+ 的 `Android/data` 仍受系统限制，个别目录读不到时逐目录容错跳过。
- WMA / APE 能否**播放**取决于设备是否带对应解码器（media3 不内置这两种 decoder）；扫描、读元信息、分类、加入歌单不受影响，缺解码器的会在播放时报错。
- 「直出」的边界：App 层完全不碰样本，但 media3 / 系统音频层若因设备不支持 192 kHz 的浮点 AudioTrack 而做重采样，由系统决定，本 App 不主动降位深或削波。若个别设备仍有兼容性问题，请实机反馈具体机型与文件格式。
- 26.12.21 及更早改动全部保留。

等效验证 7 组：Manifest 三项权限与 legacy 声明、权限状态机（引导 / 授权重扫 / 不重复弹 / 前台补扫）、全盘递归模拟（7 格式 + 深层目录 + 外置 SD + 无权限目录 + 非音频过滤）、四层元信息兜底、PCM 直通逐值不变（含 >0 dBFS，仅 NaN/Inf 置 0）、链路配置（浮点输出 / offload / 96MiB）、无感与早期改动未动 + 9 文件括号平衡。
