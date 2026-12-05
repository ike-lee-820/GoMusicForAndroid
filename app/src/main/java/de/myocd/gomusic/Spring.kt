package de.myocd.gomusic

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp

/**
 * 26.12.13：可中断的阻尼弹簧动画（取代固定时长的 ease-out / cubic-bezier 曲线）。
 *
 * 运动方程（时间单位统一为**秒**）：
 *
 * ```
 * x'' + 2ζωx' + ω²(x - target) = 0
 * ```
 *
 * - `x`         = [position]，当前位置（px）
 * - `x'`        = [velocity]，当前速度（px/s）
 * - `x''`       = 当前加速度
 * - `target`    = [target]，目标位置
 * - `ζ` (zeta)  = 阻尼比，见 [zeta]
 * - `ω` (omega) = 固有角频率，见 [omega]
 *
 * 对外只暴露两个更好懂的参数：
 * - [durationSec]：感知持续时间（秒），越小越快越紧致；换算 `omega = 2π / duration`
 * - [bounce]：0 ~ 0.9，弹性 / 越过目标的程度；换算 `zeta = 1 - bounce`
 *   - `0`：临界阻尼，基本不越过目标，类似自然缓出
 *   - `0.05~0.15`：轻微弹性，适合大部分界面动画
 *   - `0.2~0.3`：明显回弹
 *   - 更大：多次振荡
 * - 默认 `duration = 0.5s`、`bounce = 0.16`。
 *
 * 每帧用**半隐式欧拉**积分：先按当前速度算加速度、更新速度，再用新速度更新位置；
 * `deltaTime` 较大时按 `1/240s` 拆子步，避免掉帧 / 长帧导致数值发散（抖动）。
 *
 * 中断与重新定向：
 * - [retarget] 只改 `target`，**保留 `position` 与 `velocity`**；不把速度归零、
 *   不重新开始一段固定时长的缓动动画。
 * - [beginDrag] / [dragTo] / [endDrag]：用户拖动时由用户直接控制 `position`，
 *   按位移与 `dt` 估算 `velocity`；松手后保留释放瞬间的速度与位置继续运动。
 * - [step] 只有在 [isSettled]（位置和速度都足够接近目标）时才吸附并停止，
 *   不会在曲线终点硬切。
 * - 从静止突然获得第一个输入：用 [retarget]，弹簧从 0 速度自然加速到新目标，
 *   不会瞬移；[snap] 只用于「首次定位」这类非输入场景。
 * - [glide]：画布拖动 / 滑条 —— 不回弹、不带目标拉力，只让速度按指数摩擦衰减，
 *   位置带惯性慢慢滑到停止。
 */
class DampedSpring(
    durationSec: Float = 0.5f,
    bounce: Float = 0.16f,
    position: Float = 0f,
    velocity: Float = 0f,
    target: Float = 0f,
) {
    /** 感知持续时间（秒），最小 0.01s 防止除零 */
    var durationSec: Float = durationSec.coerceAtLeast(0.01f)
        set(v) { field = v.coerceAtLeast(0.01f) }

    /** 弹性 0~0.9 */
    var bounce: Float = bounce.coerceIn(0f, 0.9f)
        set(v) { field = v.coerceIn(0f, 0.9f) }

    /** 固有角频率 ω = 2π / duration */
    val omega: Float get() = 2f * PI.toFloat() / durationSec

    /** 阻尼比 ζ = 1 - bounce */
    val zeta: Float get() = 1f - bounce

    var position: Float = position
    var velocity: Float = velocity
    var target: Float = target

    /** retarget 时的起点，用来给界面算连续进度（高亮交叉淡化） */
    var from: Float = position

    /** 停止阈值：位置 px、速度 px/s，两者同时满足才停 */
    var settlePosition: Float = 0.08f
    var settleVelocity: Float = 1.5f

    /** 拖拽中由用户直接控制，积分暂停 */
    var dragging: Boolean = false

    /**
     * 26.12.14：目标仍在逐份前移时置 false，禁止 [settleIfNeeded] 提前吸附。
     * 否则每 50ms 一份之间会「停一下再起步」，反而变成新的顿挫。
     */
    var allowSettle: Boolean = true

    /**
     * 重新定向：只改目标，保留当前位置与速度。
     * 若上一次动画还在运动，`from` 不重置，进度曲线不会突然回到 0。
     */
    fun retarget(t: Float) {
        if (isSettled()) from = position
        target = t
    }

    /** 施加位移 / 速度冲量，不重置 velocity（逐句接力用） */
    fun kick(deltaPosition: Float, deltaVelocity: Float = 0f) {
        position += deltaPosition
        velocity += deltaVelocity
    }

    /** 仅用于「首次定位」这类非输入场景直接落位；一切输入都走 [retarget] */
    fun snap(t: Float) {
        position = t
        target = t
        from = t
        velocity = 0f
    }

    fun beginDrag() { dragging = true }

    /** 由用户直接控制 position，velocity 由指针 / 列表位移估算后传入 */
    fun dragTo(pos: Float, vel: Float) {
        position = pos
        velocity = vel
        target = pos
        from = pos
    }

    /** 松手：只结束拖拽标记，position 与 velocity 原样保留 */
    fun endDrag() { dragging = false }

    /** 位置与速度都足够接近目标 */
    fun isSettled(): Boolean =
        abs(position - target) <= settlePosition && abs(velocity) <= settleVelocity

    private fun settleIfNeeded(): Boolean {
        if (!isSettled()) return false
        position = target
        velocity = 0f
        return true
    }

    /**
     * 半隐式欧拉一步。`dtSec` 单位秒。
     *
     * ```
     * acceleration = -2*ζ*ω*velocity - ω²*(position - target)
     * velocity    += acceleration * h
     * position    += velocity * h
     * ```
     *
     * 大 `dtSec` 拆成 ≤ 1/240s 的子步，最多 96 步；返回 true 表示已停止。
     */
    fun step(dtSec: Float): Boolean {
        if (dtSec <= 0f) return isSettled()
        if (dragging) return false
        val maxH = 1f / 240f
        val n = ceil(dtSec / maxH).toInt().coerceIn(1, 96)
        val h = dtSec / n
        val om = omega
        val om2 = om * om
        val twoZetaOmega = 2f * zeta * om
        repeat(n) {
            val acceleration = -twoZetaOmega * velocity - om2 * (position - target)
            velocity += acceleration * h
            position += velocity * h
        }
        return if (allowSettle) settleIfNeeded() else false
    }

    /**
     * 画布拖动 / 滑条：不回弹、不拉向目标，只让速度指数衰减，位置带惯性滑行。
     * 返回 true 表示速度已衰减到可视为停止。
     */
    fun glide(dtSec: Float, frictionPerSec: Float = 4.6f): Boolean {
        if (dtSec <= 0f) return abs(velocity) <= settleVelocity
        val maxH = 1f / 240f
        val n = ceil(dtSec / maxH).toInt().coerceIn(1, 96)
        val h = dtSec / n
        val decay = exp(-frictionPerSec * h)
        repeat(n) {
            velocity *= decay
            position += velocity * h
        }
        if (abs(velocity) <= settleVelocity) {
            velocity = 0f
            return true
        }
        return false
    }

    /** 0→1 连续进度（回弹时钳制），供高亮交叉淡化使用 */
    val progress: Float
        get() {
            val span = target - from
            if (abs(span) <= 1e-4f) return 1f
            return ((position - from) / span).coerceIn(0f, 1f)
        }
}

/**
 * 歌词页的弹簧场：列表整体位移一个弹簧，每条歌词行一个弹簧。
 *
 * 26.12.13 把「每一句依次 +50ms」只留给了行波纹，列表整体却变成
 * **一次 retarget 到总位移** —— 一条单调逼近曲线，滚动本身没有逐句节奏；
 * 行波纹又是「瞬间 kick 到 -20dp 再几乎临界阻尼地单调回落」，8 行重叠
 * 在 ~0.7s 里，幅度只差 0.55~1.0，看上去就是一片一起轻轻抬落。
 *
 * 26.12.14 把层次还给两个层面，仍然全是弹簧、没有任何固定时长曲线：
 *
 * · **整体滚动逐份接力**：总位移按可见行拆成 n 份（当前句那一份权重最大），
 *   每 50ms 用 `retarget(target + share)` 把目标往前推一份。弹簧的 position /
 *   velocity 全程保留，速度曲线因此出现「一句一推」的起伏；份额没放完前
 *   `allowSettle=false`，不会在两份之间停一下再起步；长帧一帧补多份，不丢句。
 * · **行波纹改传播波**：不再瞬移 position，改成给**初速度**（从 0 连续上抬
 *   再回落）；每行在本轮按 `j` 把 duration / bounce 略微拉长、拉弹
 *   （基准仍是 0.5s / 0.16），越往后的行波峰越晚、回落越软，波在时间上
 *   被拉开而不是叠成一片；`depthOf` 旧句起点 0.55→0.24、未来句不再两行
 *   并列（0.30/0.15/0.15 → 0.52/0.34/0.16），每一行幅度都不同。
 *
 * 中断时所有弹簧保留 position / velocity，新一轮只追加冲量与新目标；
 * 没有统一结束时刻，各自在双阈值满足时才停。
 */
class LyricSpringField(
    durationSec: Float,
    bounce: Float,
    lineCount: Int,
) {
    private val baseDuration = durationSec
    private val baseBounce = bounce

    val scroll = DampedSpring(durationSec, bounce)
    val lines: List<DampedSpring> = List(lineCount) { DampedSpring(durationSec, bounce) }

    /** 已经应用到 LazyColumn 的累计位移 px */
    var applied: Float = 0f
    /** 待切换的高亮行（非逐字歌词，弹簧停稳后才把高亮交过去） */
    var settleIndex: Int? = null
    /** 松手后无自动目标时，用无回弹的摩擦滑行（画布 / 滑条式惯性） */
    var glideMode: Boolean = false

    private var roundIndices: List<Int> = emptyList()
    private var roundRank = 0
    private var roundStartNs = 0L
    private val fired = HashSet<Int>()

    /** 26.12.14：本轮总位移拆成的 n 份，以及已释放到第几份 */
    private var scrollShares: FloatArray = FloatArray(0)
    private var scrollFired = 0
    /** 高亮淡化用的连续进度（不依赖会被逐份改写的 target） */
    private var roundFrom = 0f
    private var roundTotal = 0f

    /**
     * 开新一轮：从**当前 position / velocity** 继续（只把旧目标取消，不清速度），
     * 记下可见行、目标行序号与总位移；不清空任何弹簧的运动状态。
     */
    fun startRound(indices: List<Int>, rank: Int, nowNs: Long, totalOffset: Float) {
        roundIndices = indices
        roundRank = rank
        roundStartNs = nowNs
        fired.clear()
        glideMode = false

        // 旧轮尚未走完的目标作废，但 position / velocity 原样保留 —— 重新定向
        scroll.retarget(scroll.position)
        roundFrom = scroll.position
        roundTotal = totalOffset

        val n = indices.size.coerceAtLeast(1)
        // 每份权重以当前句为峰：靠近 j=rank 的那一份推得最多，
        // 于是弹簧速度曲线是「先渐强 → 主推 → 渐弱」的一波，而不是匀速。
        val w = FloatArray(n) { j ->
            val d = abs(j - rank).toFloat() / n.toFloat()
            1f + 0.9f * (1f - d).coerceAtLeast(0f)
        }
        val sum = w.sum()
        scrollShares = FloatArray(n)
        var acc = 0f
        for (k in 0 until n) {
            val v = if (k == n - 1) totalOffset - acc
            else totalOffset * w[k] / sum
            scrollShares[k] = v
            if (k < n - 1) acc += v
        }
        scrollFired = 0
        scroll.allowSettle = false

        // 每行弹簧参数按本轮序号 j 渐变得软、慢、弹，形成向外扩散的波
        indices.forEachIndexed { j, idx ->
            val sp = lines.getOrNull(idx) ?: return@forEachIndexed
            sp.durationSec = baseDuration + j * 0.015f
            sp.bounce = (baseBounce + j * 0.02f).coerceAtMost(0.34f)
        }
    }

    /** 取消本轮份额（用户拖动 / 尾奏 / 大幅跳转），不动弹簧的 position / velocity */
    fun cancelRound() {
        roundIndices = emptyList()
        fired.clear()
        scrollShares = FloatArray(0)
        scrollFired = 0
        scroll.allowSettle = true
    }

    /**
     * 每 50ms 把整体滚动的目标往前推一份；长帧可一帧补多份，一句都不会漏。
     * 返回 true 表示所有份额已释放，弹簧才被允许自然收敛停止。
     */
    fun stepScroll(nowNs: Long, stepMs: Long): Boolean {
        while (scrollFired < scrollShares.size &&
            nowNs - roundStartNs >= scrollFired.toLong() * stepMs * 1_000_000L) {
            scroll.retarget(scroll.target + scrollShares[scrollFired])
            scrollFired++
        }
        val all = scrollFired >= scrollShares.size
        scroll.allowSettle = all
        return all
    }

    /** 高亮交叉淡化：基于本轮起点与总位移，target 逐份前移也不会跳 */
    val scrollProgress: Float
        get() {
            if (abs(roundTotal) <= 1e-4f) return 1f
            return ((scroll.position - roundFrom) / roundTotal).coerceIn(0f, 1f)
        }

    /** 每行按 j×50ms 依次获得**速度冲量**（不瞬移），随后各自积分一步 */
    fun stepLines(dtSec: Float, nowNs: Long, stepMs: Long, liftPx: Float) {
        for (j in roundIndices.indices) {
            val idx = roundIndices[j]
            if (idx in fired) continue
            if (nowNs - roundStartNs < j.toLong() * stepMs * 1_000_000L) continue
            fired.add(idx)
            val sp = lines.getOrNull(idx) ?: continue
            val depth = depthOf(j)
            // 起点 position 不变（上一轮没停完就保留），只加速度：
            // 等效实测 ζ≈0.84 时峰值位移约 0.41*v0/ω，乘 2.45 才到 liftPx*depth；
            // 峰值到位后「近处抬得多、远处抬得少」才看得出来。
            sp.kick(0f, -liftPx * depth * sp.omega * 2.45f)
        }
        for (sp in lines) sp.step(dtSec)
    }

    /** 26.12.14：梯度拉大 —— 旧句 0.24→0.85、当前句 1.0、未来句 0.70→0.08 */
    private fun depthOf(j: Int): Float {
        val rank = roundRank
        return when {
            j < rank -> 0.24f + 0.61f * (j.toFloat() / rank.coerceAtLeast(1).toFloat())
            j == rank -> 1f
            else -> (0.70f - (j - rank).toFloat() * 0.18f).coerceAtLeast(0.08f)
        }
    }
}
