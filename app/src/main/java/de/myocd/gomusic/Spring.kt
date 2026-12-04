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
        return settleIfNeeded()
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
 * 26.12.11 的「每一句依次 +50ms，每一句都要」保留，但把固定时长的钟形波纹
 * 换成「按 j×50ms 施加一次位移冲量，然后各自用阻尼弹簧回落到 0」：
 * - 中断时每条弹簧都保留自己的 position / velocity，新一轮只再加冲量；
 * - 没有统一的「动画结束时刻」，每条在位置与速度都够近时才各自停，
 *   因此不再出现整屏一起急停。
 */
class LyricSpringField(
    durationSec: Float,
    bounce: Float,
    lineCount: Int,
) {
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

    /** 开新一轮：记下本轮可见行与目标行序号，不清空任何弹簧的当前状态 */
    fun startRound(indices: List<Int>, rank: Int, nowNs: Long) {
        roundIndices = indices
        roundRank = rank
        roundStartNs = nowNs
        fired.clear()
    }

    /** 每行按 j×50ms 依次获得冲量；随后所有行各自积分一步 */
    fun stepLines(dtSec: Float, nowNs: Long, stepMs: Long, liftPx: Float) {
        for (j in roundIndices.indices) {
            val idx = roundIndices[j]
            if (idx in fired) continue
            if (nowNs - roundStartNs < j.toLong() * stepMs * 1_000_000L) continue
            fired.add(idx)
            lines.getOrNull(idx)?.kick(-liftPx * depthOf(j))
        }
        for (s in lines) s.step(dtSec)
    }

    /** 当前句幅度最大，旧句渐增，未来句渐弱 —— 层次保留，但不截断任何一句 */
    private fun depthOf(j: Int): Float {
        val rank = roundRank
        return when {
            j < rank -> 0.55f + 0.45f * (j.toFloat() / rank.coerceAtLeast(1).toFloat())
            j == rank -> 1f
            else -> (0.45f - (j - rank).toFloat() * 0.15f).coerceAtLeast(0.15f)
        }
    }
}
