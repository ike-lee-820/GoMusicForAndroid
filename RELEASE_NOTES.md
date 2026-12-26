# GoMusic 26.12.58

versionCode 262 / versionName `26.12.58`。**修复录制歌词上下滚动卡顿、逐字扫光颜色错误**。

改动前建了回滚点：远端 tag `backup-26.12.57` 与分支 `backup/pre-26.12.58`，均指向 `d2f7227`（26.12.57）。
本版只改 `RecorderRenderer.kt`（+206 / −106）。

## 一、逐字扫过应该是黑色，不是灰色

26.12.57 把「左亮 / 10 档软过渡 / 右暗」编码成一条 `Shader.TileMode.CLAMP` 的 `LinearGradient`，依赖 shader 在端点外复制首/末色来铺满字形。部分 ROM 的 `Canvas.drawText` + shader 并不按 CLAMP 语义铺满，已扫过侧拿到的仍是灰 —— 于是出现「整句都灰、到句末才黑一下又立刻变灰」。

现在不再依赖平铺语义，改成**显式三段、互不重叠**：

1. 整行先画 `dark`（未扫过＝灰）
2. `clipRect` 到 `[0, bnd−half)`，用 `p.color = bright` 画一次 —— **已扫过区就是纯黑**，颜色由 Paint 直接决定
3. 只在边界字内 `≤14% 字宽` 的窄带 `clipRect`，画 10 档渐变做软过渡；色表按 alpha 量化缓存，不每帧新建数组

每行最多 3 次 drawText + 2 组 save/clip/restore，仍远少于旧版的约 827 次 Canvas 操作。

**再加一层 alpha 兜底**：逐字行的 `alpha` 原本只看 `w.activeIndex(posMs)`；若它与逐字时间轴偶有偏差，当前行会掉到 `0.32`，`bright` 也只是一档灰。现在「本行确有 ACTIVE 字」即拿满 alpha，扫光行永远是黑。

## 二、上下滚动卡顿

逐字相关每帧对象分配约 **576 → 1**：

| 旧 | 新 |
|---|---|
| 每帧把整首歌几百行 `map { it.startMs }` 成 `List<Long>` | 按歌词模型 identity 缓存 `LongArray` 时间轴 |
| 每帧新建 shares 的 2 个 `FloatArray` | 按 n/rank 缓存 |
| 布局缓存用 `i.toString()` 作 key（25 个 String/帧） | `HashMap<Int, …>` Int key |
| 每帧 2 个 `HashMap`（blocks / extra） | 复用 `arrayOfNulls<RecBlockGeom>` + `FloatArray offsets` |
| 每帧每块 `WordLyricParser.frameAt` 造 25×20 个 `CharFrame` | `recWordEdge` 读预存的 `charBegins` / `charEndsMs`，零对象 |

`recWordEdge` 与 `frameAt` 完全同式（`effEnd` 用 `durMs>0 ? endMs : nextStart`），250 个时刻逐点比对最大差 **0**，边界与播放器 `WordLineText` 的逐字进度严格一致。

## 等效验证

| 组 | 结果 |
|---|---|
| 扫光颜色 | 三段覆盖连续、已扫过区恒由 `bright` 直接画，不经过 CLAMP ✅ |
| alpha 兜底 | activeIndex 失准但有 ACTIVE 字 → alpha=1.0 ✅ |
| 每帧分配 | 时间轴/shares/Int key/复用窗口/零 CharFrame，576→1 ✅ |
| 边界等价 | 250 个时刻 `recWordEdge` vs `frameAt` 最大差 0 ✅ |
| 播放器继承 | 行高比、交叉淡化、制作信息、三点、弹簧、底部关动画全保留 ✅ |

## 说明

- 过渡带仍严格限制在边界所在字内（`minOf(14% 字宽, 字内已亮宽, 字内未亮宽)`），与播放器 `WordLineText` 一致。
- 每行 2 组 `save/clip/restore` 是换取颜色确定性的代价；相比旧版每字一组仍减少 90% 以上 Canvas 操作。
- 沙盒直连该域仍 403，**未做实机画面/录制验收**，以 CI 编译＋签名校验为准。建议实机录一段带逐字歌词的歌，确认字被逐个「扫黑」、上下滚动不顿。
- 26.12.57 及更早改动全部保留。
