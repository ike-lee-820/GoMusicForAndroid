# GoMusic 26.12.55

versionCode 259 / versionName `26.12.55`。**录制功能完全重做** ＋ **歌单同步补强**。

改动前建了回滚点：远端 tag `backup-26.12.54` 与分支 `backup/pre-26.12.55`，均指向 `f217f04`（26.12.54）。

## 一、探测源码：截图里的「当前横屏播放器原生样式」是什么

截图是 `HigPlayerRoot`（`HigPlayer.kt`）的横屏分支，不是 `Screens.kt` 的 `WidePlayerPane`：

- `HigPlayer.kt:285-329`：`BoxWithConstraints` 里 `land = maxWidth > maxHeight * 1.15f`，横屏时 `CompositionLocalProvider` 包一层 `Row`，**左右各 `Modifier.weight(0.5f)`**；左 `CoverPane(vm, s, compact = true)`，右 `WordLyricsList(vm, go, compact = true)`，横屏没有封面页。
- 背景（`HigPlayer.kt:267-284`）：`go.playerBg` + `AsyncImage(blur(42.dp))` 模糊高清封面 + `go.scrim`，浅色主题下就是截图里的米白/浅粉底。
- 左栏 `CoverPane`（`HigPlayer.kt:477-589`）：大封面 `side = minOf(maxWidth*0.74f, maxHeight*0.92f)`；信息行 `Text(title, 22.sp, FontWeight.SemiBold, color = go.on)` + `Text(artist, 17.sp, color = go.muted)`，右侧 `FavoriteStar` 与「更多」两个 `HigRoundBtn` 圆钮 —— 与截图左下「圣诞结 / 陈奕迅」＋星标＋⋮ 完全一致。
- 右栏 `WordLyricsList`（`HigPlayer.kt:1195+`）：大字歌词列，当前句深色加粗、其余灰色，`lyricSizeSp` / `rowGap` / `FontWeight(lyricWght)` 控制字号、行距、字重。

## 二、录制功能完全更改

### 删除所有录制样式
- 删 `RecStyle`（经典 / 圆盘）、`RecorderConfig.style`、录制页「样式」选项、`RecRecord.style` 与历史页样式文案、引擎日志里的样式名。
- 删 `drawClassicInfo` / `drawDiscInfo` / `drawClassicLyrics` / `drawArcLyrics` / `drawProgress`，以及 `StaticKey.style`、`frameSig` 里的样式分支。全项目无残留。

### 唯一一套画面 = 横屏播放器原生样式
`drawNativeInfo` + `drawNativeLyrics`：
- 左：圆角大封面（center-crop，`side = min(infoW*0.74, h*0.60)`）、深色粗歌名、灰色歌手、空心星与三点两个圆钮
- 右：左对齐大字歌词列，当前句 `Color.rgb(20,18,22)` 加粗、其余 `argb(96~166, 112,108,116)` 灰色，折行最多 3 行 + 译文最多 2 行
- 底：封面模糊底 + `argb(168, 249,246,244)` 浅色 scrim（对应 `go.scrim`）；画面内不再画进度条（截图中也没有）

### 全时间预览
预览从「固定歌曲一半时那一帧」改为：
- `Slider` 覆盖 `0..duration`，可拖到整首任意时刻，帧由 `previewPos` 通过 `recLyricPos` 纯函数计算（跳时刻、帧重排、缓存都安全）
- 「预览播放」按真实经过时间每 50ms 推进，到尾自动停止；拖动即暂停
- 显示 `全时间预览 mm:ss / mm:ss` 与两端时间

### 自定义专辑图片
录制页「更换图片 / 清除」：选图解码后限到 2048，落盘 `filesDir/rec_custom_cover.png`（与任务快照 `rec_cover.png` 不冲突）；`produceState` 以 `cfg.customCoverPath` 优先，预览与 `RecJob.cover` 用同一张，后台续跑快照也自动带上。

### 歌词 / 信息栏的字体·字号·间距·字重
| | 歌词 | 信息栏 |
|---|---|---|
| 字体 | `fontMode` / `fontPath`（含导入） | `infoFontMode` / `infoFontPath`（独立导入） |
| 字号 | `lyricSizeSp` 8–96 | `infoSizeSp` 10–64 |
| 行距 | `lyricSpacing` 0.7–2.0 | `infoSpacing` 0.7–2.0 |
| 字重 | `fontWeight` 100–900 | `infoWeight` 100–900 |

`recPaint(mode, weight, tf)` 分别注入：可变字体写 `'wght'` 轴，系统字体按 ≥600 用伪粗体；当前句额外 +100 字重。`renderRecFrame` 新增 `infoTf`，经 `RecJob.infoTypeface` → `RecorderJobStore` 恢复 → 编码器，保证预览与成品同参数。旧配置（无 `lyricSpacing` 键）自动迁移到原生默认排版，比例 / 分辨率 / 音质 / 自定义 LRC / 音频设置保留。

## 三、歌单依旧不同步

按你定的规则「第一次同步后除非手动同步，否则一切修改本地优先、每一处修改上传网易云」，本版补的是**改动被吞**的链路：

- 新增 `Prefs.nmPendingUploadIds`：改动发生在未登录 / 离线 / 云端写熔断时先入队，不再静默丢失
- 恢复联网、回前台、登录成功、开启网易云开关时 `replayPendingUploads()` 逐张重放 `reconcilePlaylistToCloud`
- 对账完成出队并记 `add/del/order` 诊断日志；`cloudReadOnly` 直接出队；写熔断保留队列等下次会话
- 手动同步不再用云端标题 / 封面覆盖本地（`local[at]` 的 `name = old.name`、`cover = old.cover ?: g.cover`），本地优先
- 自动进入仍**不拉云端覆盖本地**（26.12.53 规则不变），云端新增歌单请点「强制全部同步」

## 等效验证

| 组 | 结果 |
|---|---|
| 样式删除 | 全项目 `RecStyle`/两套绘制/样式字段残留 0 ✅ |
| 原生几何 | HigPlayer 的 land/CoverPane/WordLyricsList 关键参数与渲染器逐项对齐 ✅ |
| 全时间预览 | 任意拖动、自动播放到尾停止、越过时长自动停 ✅ |
| 自定义封面 | 私存路径不与任务快照冲突、预览/编码共用 ✅ |
| 两套排版 | 字体/字号/行距/字重独立、边界收敛、预览与编码同参数 ✅ |
| 旧配置迁移 | 无 `lyricSpacing` 键 → 原生默认，用户选择保留 ✅ |
| 补传队列 | 离线 2 张入队→联网清空；写熔断保留→重登清空 ✅ |

## 说明

- 录制画面只有一套，样式选择入口已消失；旧录制历史记录里的样式字段不再显示（旧 JSON 兼容忽略）。
- 字重 100–900 对内置可变字体精确生效，系统字体只有「常规 / 伪粗」两态，这是系统限制。
- 「预览播放」只推动画面时间轴，不出声、不影响正在播放的歌曲（进入录制页仍会暂停播放）。
- 沙盒直连该域仍 403，**未做实机画面/录制/同步验收**，以 CI 编译＋签名校验为准。建议实机：开录制页拖时间轴看任意时刻歌词、换自定义专辑图片、分别调歌词与信息栏排版，再生成一段视频核对所见即所得；歌单在离线时改一次，联网后开网络日志看是否有补传对账。
- 26.12.54 及更早改动全部保留。
