# GoMusic 26.12.56

versionCode 260 / versionName `26.12.56`。**录制原生样式精修，完全继承播放器**。

改动前建了回滚点：远端 tag `backup-26.12.55` 与分支 `backup/pre-26.12.56`，均指向 `c832ad7`（26.12.55）。

## 一、录制原生样式精修

### 删除星星和三个点按钮
`RecorderRenderer` 里 `drawNativeInfo` 拆成 `drawNativeCover`（静态层）与 `drawNativeInfoText`（动态层），删掉 `HigRoundBtn` 两个圆钮、`starOutline` 空心五角星路径与三点绘制；信息栏文字宽度从「减掉按钮区」改为占满信息区。

### 歌名、歌手过长走马灯
新增 `drawMarqueeText`：静止 `REC_MARQUEE_HOLD_MS` 后按 `REC_MARQUEE_SPEED` 向左匀速滚动，第二份文本紧跟补进右侧，滚满一个 span 无缝回到起点；用 `positionMs` 作时钟，预览拖到任意时刻都是确定的一帧。短文本直接画。`frameSig` 对长文本加 40ms 量化桶，短文本仍走整帧复用。

### 允许调整专辑图片大小
`RecorderConfig.coverScale`（0.40–1.60），录制页「专辑图片大小」步进；`recCoverSide` 把边长钳制在信息区宽度与「画面高 − 文字区」内，放大也不盖文字、不溢出右栏。静态封面层 key 带上 `coverScale`，改值立即生效。

### 删除背景选择功能
删 `REC_BG_MODES`、`bgMode` 字段、录制页「背景」选项，以及雨季的 `RainGlsl.render` / GL 空帧判定、雪天 `drawSnowLayer` / `SnowEffect`、引擎的雪天音频包络解码和三个频段能量。背景固定继承 `HigPlayerRoot`：等比放大的模糊封面 + `go.scrim` 浅色层。旧配置里的 `bgMode` 由 `ignoreUnknownKeys` 忽略。

## 二、录制的样式完全继承播放器

### 逐字歌词界面排版
数据链路改为与 `vm.wordLyric` 同源：`RecorderFlow` 用 `Netease.lyricRawAll(id)` 取 `/lyric/new` 六轨（yrc / lrc / ytlrc / yromalrc / tlyric / romalrc），`LyricTracks` 落盘、`buildWordLyric` 调 `WordLyricParser.parse`；`RecJob.word` / `RecorderJobStore` 快照把模型带到预览、编码与服务回收续跑（自定义 LRC 时退化为行级模型）。

`drawNativeLyrics` 按 `HigPlayer.kt` 的 `WordLyricsList` 逐项重写：

| 播放器 | 录制 |
|---|---|
| `WordLineText` 逐字 `frameAt`、亮/暗两档、14% 字宽 10 档软过渡 | `drawWordLine` + `drawBandText` 分段裁切上色 |
| 制作信息 `0.46` 限 10–16sp、`go.muted*0.6` | 同 |
| 译文 `0.50` 限 10–18、罗马音 `0.42` 限 9–15，4dp / 3dp 间距 | 同（按输出 scale 归一化） |
| 前奏间奏 `InterludeDots` 三点灰→黑、间距收拢、段尾淡出 | `drawInterludeDots` |
| alpha `1 / 0.32`，行级 `0.32+0.68*(f+t)` 交叉淡化 | 同 |
| `LYRIC_LINE_HEIGHT_RATIO` 行高 + `rowGap` | `recLineH` |

### 歌词滚动动画
播放器的 `LyricSpringField`（`Spring.kt`）是逐帧积分状态机，录制却是离线编码 + 任意时刻预览，必须能在给定 `posMs` 直接求帧。因此用**同一个阻尼谐振子的解析解**叠加，常量与 `HigPlayer.kt:1186-1190` 对齐（`0.5s` / `0.16` / `CASCADE_STEP_MS=50` / `LYRIC_LIFT_DP=24`）：

- 目标阶跃响应 `S(t)=1-e^{-ζωt}(cos ωd t + ζω/ωd sin ωd t)`
- 初速度响应 `R(t)=(v0/ωd)e^{-ζωt} sin ωd t`
- 整体滚动「逐份接力」：按可见行拆份，每 50ms 释放一份目标阶跃并线性叠加
- 行波纹「传播波」：每行按 j×50ms 获得初速度冲量后各自回落
- 高亮交叉淡化用本轮 `scrollProgress`

数值验证：解析 `S(0.5s)=1.0070`，播放器 `DampedSpring.step` 数值积分 `1.0000`，差 `0.0070`。

### 底部滚不动时关闭动画
`recScrollAt` 在 `idx >= times.lastIndex - half`（下面已不足半屏行）时直接返回 `RecScroll(idx, lines全0, progress=1, animate=false)` —— 整数行、无弹簧余量、无行波纹，**不再使用歌词滚动动画**；帧签名也带弹簧量化 `sprQ`，保证缓存 key 与实际画面一致。

## 等效验证

| 组 | 结果 |
|---|---|
| 按钮删除 | 圆钮/星形路径残留 0，文字占满信息栏 ✅ |
| 走马灯 | 超宽才滚、静止停留、双份无缝、帧签名量化 ✅ |
| 封面缩放 | UI 步进 + 钳制 + 静态层 key ✅ |
| 背景删除 | 三选一/雨 GL/雪粒子/雪天包络全删 ✅ |
| 逐字排版 | 六轨→WordLyric→预览/编码/续跑全链路 ✅ |
| 弹簧动画 | 解析解与播放器数值积分差 0.0070 ✅ |
| 底部动画 | 末尾 half 行内 animate=false、整数行、波纹 0 ✅ |

## 说明

- 逐字扫光依赖 `/lyric/new` 的 yrc 轨；无 yrc 时退化为播放器的行级大字 + 交叉淡化，界面排版仍是同一套。
- 解析弹簧是播放器逐帧积分的等价闭式解，允许任意时刻直接求帧；极短句连切时不会像状态机那样累积未收敛速度，这是离线编码必需的取舍。
- 走马灯与行波纹都是时间轴纯函数，预览拖时间轴、编码跳帧、整帧缓存都不会错位。
- 沙盒直连该域仍 403，**未做实机画面/录制验收**，以 CI 编译＋签名校验为准。建议实机：开录制页换自定义封面并调大小、看超长歌名走马灯、拖到歌曲末尾确认歌词不再抖、生成一段视频核对逐字扫光与滚动。
- 26.12.55 及更早改动全部保留。
