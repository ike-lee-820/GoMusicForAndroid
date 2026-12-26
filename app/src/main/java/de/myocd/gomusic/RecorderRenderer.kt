package de.myocd.gomusic

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.PI
import kotlin.math.sin

/**
 * 26.12.55：录制文字 Paint。歌词与信息栏各用自己的字体来源与字重；
 * 可变字体写 wght 轴，系统字体按 >=600 用伪粗体兜底。
 */
private fun recPaint(mode: String, weight: Int, tf: Typeface?): Paint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = tf ?: Typeface.DEFAULT
        val w = weight.coerceIn(REC_WEIGHT_MIN, REC_WEIGHT_MAX)
        if (mode != "系统默认") runCatching { setFontVariationSettings("'wght' $w") }
        isFakeBoldText = mode == "系统默认" && w >= 600
    }

/** 一帧需要的全部素材。预览与正式编码共用，保证「所见即所得」。 */
data class RecFrameState(
    val song: Song,
    val cover: Bitmap?,
    val rows: List<LyricRow>,
    /** 26.12.56：逐字歌词模型，完全继承播放器 WordLyricsList 的排版 */
    val word: WordLyric? = null,
    val positionMs: Long,
    val durationMs: Long,
    /** 兼容旧调用；雪天改用下面三个频段 */
    val energy: Float = 0.35f,
    /** 对应 sn.html 的 energy.bass / mid / high，每 100ms 一组，0–1 */
    val bass: Float = 0f,
    val mid: Float = 0f,
    val high: Float = 0f,
)

/** 按全体偏移算出当前高亮行 */
fun recActiveRow(st: RecFrameState, offsetMs: Long): Int {
    val t = st.positionMs - offsetMs
    if (st.rows.isEmpty() || t < 0) return -1
    var idx = -1
    for (i in st.rows.indices) {
        if (st.rows[i].timeMs >= 0 && st.rows[i].timeMs <= t) idx = i else break
    }
    return idx
}

// ===================================================================
// 26.12.56：歌词滚动动画 —— 播放器 LyricSpringField 的时间轴解析版
//
// 播放器的弹簧场是逐帧积分的状态机（Spring.kt 的 DampedSpring.step /
// LyricSpringField.stepScroll / stepLines），只在「每帧接着上一帧」时成立。
// 录制是离线逐帧编码、预览还能拖到任意时刻，必须能在给定 posMs 直接求出
// 该帧的弹簧位移，所以这里用同一个阻尼谐振子的**解析解**叠加，参数与
// HigPlayer.kt:1186-1190 的常量逐项对齐：
//   ω = 2π / 0.5，ζ = 1 - 0.16，ωd = ω√(1-ζ²)
//   目标阶跃响应 S(t) = 1 - e^{-ζωt}(cos ωd t + ζω/ωd sin ωd t)
//   初速度响应  R(t) = (v0/ωd) e^{-ζωt} sin ωd t
// 整体滚动「逐份接力」= 每 50ms 释放一份目标阶跃并线性叠加；
// 行波纹「传播波」= 每行按 j×50ms 获得初速度冲量后各自回落。
// ===================================================================

private const val REC_SPRING_DURATION_SEC = 0.5f
private const val REC_SPRING_BOUNCE = 0.16f
private const val REC_CASCADE_STEP_MS = 50L
private const val REC_LIFT_DP = 24f
private val REC_SPRING_OMEGA = 2f * PI.toFloat() / REC_SPRING_DURATION_SEC
private val REC_SPRING_ZETA = 1f - REC_SPRING_BOUNCE
private val REC_SPRING_OMEGA_D = REC_SPRING_OMEGA *
    kotlin.math.sqrt((1f - REC_SPRING_ZETA * REC_SPRING_ZETA).coerceAtLeast(0.0001f))

/** 目标阶跃的阻尼响应（0→1，允许轻微过冲） */
private fun recSpringStep(tMs: Float): Float {
    if (tMs <= 0f) return 0f
    val t = tMs / 1000f
    val e = kotlin.math.exp(-REC_SPRING_ZETA * REC_SPRING_OMEGA * t)
    val a = cos(REC_SPRING_OMEGA_D * t)
    val b = (REC_SPRING_ZETA * REC_SPRING_OMEGA / REC_SPRING_OMEGA_D) *
        sin(REC_SPRING_OMEGA_D * t)
    return 1f - e * (a + b)
}

/** 初速度冲量的阻尼响应（从 0 连续上抬再回落到 0），返回 px */
private fun recSpringImpulse(tMs: Float, v0: Float): Float {
    if (tMs <= 0f) return 0f
    val t = tMs / 1000f
    val e = kotlin.math.exp(-REC_SPRING_ZETA * REC_SPRING_OMEGA * t)
    return (v0 / REC_SPRING_OMEGA_D) * e * sin(REC_SPRING_OMEGA_D * t)
}

/** 26.12.14 的逐份权重：靠近当前句（rank）的那一份推得最多。
 *  26.12.58：只依赖 n/rank，缓存复用，滚动时每帧不再新建两个 FloatArray。 */
private var shareN = -1
private var shareRank = -1
private var shareArr = FloatArray(0)
private fun recScrollShares(n: Int, rank: Int): FloatArray {
    if (shareN != n || shareRank != rank) {
        val w = FloatArray(n) { j ->
            val d = abs(j - rank).toFloat() / n.toFloat()
            1f + 0.9f * (1f - d).coerceAtLeast(0f)
        }
        var sum = 0f
        for (v in w) sum += v
        val out = FloatArray(n)
        var acc = 0f
        for (k in 0 until n) {
            val v = if (k == n - 1) 1f - acc else w[k] / sum
            out[k] = v
            if (k < n - 1) acc += v
        }
        shareN = n; shareRank = rank; shareArr = out
    }
    return shareArr
}

/**
 * 26.12.58：时间轴缓存。旧版每帧把整首歌几百行 `map { it.startMs }` 成
 * 新的 List<Long>（大量装箱 + 分配），上下滚动时 GC 抖动明显。
 * 按歌词模型 identity 缓存 LongArray，命中后零分配。
 */
private var axisWordId = 0
private var axisRowsId = 0
private var axisArr = LongArray(0)
private fun recTimeAxis(st: RecFrameState): LongArray {
    val wid = System.identityHashCode(st.word)
    val rid = System.identityHashCode(st.rows)
    if (wid == axisWordId && rid == axisRowsId && axisArr.isNotEmpty()) return axisArr
    val wl = st.word?.lines
    val a = if (!wl.isNullOrEmpty()) {
        LongArray(wl.size) { wl[it].startMs }
    } else {
        LongArray(st.rows.size) { st.rows[it].timeMs }
    }
    axisWordId = wid; axisRowsId = rid; axisArr = a
    return a
}

/** 26.12.14 的行波纹梯度：旧句 0.24→0.85、当前句 1.0、未来句 0.70→0.08 */
private fun recWaveDepth(j: Int, rank: Int): Float = when {
    j < rank -> 0.24f + 0.61f * (j.toFloat() / rank.coerceAtLeast(1).toFloat())
    j == rank -> 1f
    else -> (0.70f - (j - rank).toFloat() * 0.18f).coerceAtLeast(0.08f)
}

/** 一轮滚动的解析状态：整体位移、每行波纹、高亮交叉淡化进度 */
private data class RecScroll(
    val pos: Float,          // 当前连续行位置（整数行 + 弹簧余量）
    val lines: FloatArray,   // 可见行的 translationY
    val progress: Float,     // 本轮滚动进度，行级歌词高亮交叉淡化用
    val animate: Boolean,    // 底部无行可滚 = false，不使用滚动动画
)

/**
 * 26.12.56：可见歌词半窗口（上下各几行）。绘制与帧签名共用，
 * 保证「底部是否还能继续滚动」在缓存 key 和实际画面里判定一致。
 */
private fun recLyricHalf(h: Float, c: RecorderConfig): Int {
    val scale = h / 1080f
    val base = c.lyricSizeSp.toFloat()
        .coerceIn(REC_LYRIC_MIN_SP.toFloat(), REC_LYRIC_MAX_SP.toFloat()) * scale
    val lineH = base * 1.55f * c.lyricSpacing.coerceIn(REC_SPACING_MIN, REC_SPACING_MAX)
    return ((h * 0.86f / lineH) / 2f).toInt().coerceIn(2, 12) + 1
}

/** 一行歌词在画面里的高度（px），与 WordLyricsList 的 lyricLineHeight + rowGap 对应 */
private fun recLineH(h: Float, c: RecorderConfig): Float {
    val scale = h / 1080f
    val base = c.lyricSizeSp.toFloat()
        .coerceIn(REC_LYRIC_MIN_SP.toFloat(), REC_LYRIC_MAX_SP.toFloat()) * scale
    return base * LYRIC_LINE_HEIGHT_RATIO +
        c.lyricSpacing.coerceIn(REC_SPACING_MIN, REC_SPACING_MAX) * base * 0.35f
}

/**
 * 26.12.56：给定时刻的滚动弹簧状态（纯时间轴函数，跳帧 / 重排 / 缓存都安全）。
 *
 * 与播放器 LyricSpringField 的「整体逐份接力 + 每行传播波」一一对应：
 * 切句以该行 startMs 为 t=0，按可见行拆份，每 50ms 释放一份目标阶跃；
 * 每行按 j×50ms 获得初速度冲量后阻尼回落。
 *
 * **底部已无行可继续滚动时 animate=false，直接返回整数行、波纹全 0，
 * 不再使用歌词滚动动画。**
 */
private fun recScrollAt(
    st: RecFrameState, c: RecorderConfig, offsetMs: Long, half: Int, lineH: Float,
): RecScroll {
    // 26.12.56：完全继承播放器 —— 有逐字模型就用 WordLine.startMs 当时间轴，
    // 与 WordLyricsList.activeIndex 同源；行级 rows 只是没有模型时的兜底。
    val times = recTimeAxis(st)
    val lines = FloatArray(half * 2 + 1)
    if (times.isEmpty()) return RecScroll(0f, lines, 1f, false)
    val t = st.positionMs - offsetMs
    if (t < 0) return RecScroll(-1f, lines, 1f, false)
    var idx = -1
    for (i in times.indices) {
        if (times[i] >= 0 && times[i] <= t) idx = i else break
    }
    if (idx < 0) return RecScroll(-1f, lines, 1f, false)
    // 底部：下面已经不够 half 行，列表滚不动了，不做滚动动画
    if (idx >= times.size - 1 - half) {
        return RecScroll(idx.toFloat(), lines, 1f, false)
    }
    val start = times[idx].coerceAtLeast(0L)
    val dt = (t - start).toFloat()
    val n = half * 2 + 1
    val rank = half
    val shares = recScrollShares(n, rank)
    var p = 0f
    for (k in 0 until n) p += shares[k] * recSpringStep(dt - k * REC_CASCADE_STEP_MS)
    val pos = (idx - 1f + p.coerceIn(-0.02f, 1.02f)).coerceAtLeast(-1f)
    // 行波纹：可见行按 j×50ms 依次获得初速度冲量，各自阻尼回落
    // 24dp 在 1080 短边画面里约等于 72px@1080，与字号用同一个 scale
    val liftPx = REC_LIFT_DP * 3f * (lineH / recLineH(1080f, c)).coerceAtLeast(0.1f)
    for (j in 0 until n) {
        val v0 = -liftPx * recWaveDepth(j, rank) * REC_SPRING_OMEGA * 2.45f
        lines[j] = recSpringImpulse(dt - j * REC_CASCADE_STEP_MS, v0)
    }
    return RecScroll(pos, lines, p.coerceIn(0f, 1f), true)
}

/** 帧渲染统计：静态层预渲染 + 相同帧复用到底省了多少帧。 */
object RecFrameStats {
    @Volatile var frames = 0
    @Volatile var reused = 0
    fun reset() { frames = 0; reused = 0 }
    fun report(): String {
        val f = frames
        val r = reused
        return "帧渲染 $f 帧，复用 $r 帧（${if (f > 0) r * 100 / f else 0}%）"
    }
}

/**
 * 一帧的总入口。
 *
 * 26.11.24 提速核心：把「模糊背景 + 渐变 + 封面 + 歌曲信息」这些整首歌都不变的
 * 内容预渲染成一张静态层 Bitmap；再把整帧缓存起来，只要高亮行与进度条都没变化
 * 就直接贴上一帧。逐帧只剩一次 drawBitmap，不再每帧缩放封面、重建渐变、重画文字。
 * 雨季 / 雪天的粒子是唯一需要逐帧画的东西，且仍然复用静态层。
 */
fun renderRecFrame(
    cv: Canvas, st: RecFrameState, c: RecorderConfig,
    tf: Typeface?, infoTf: Typeface? = null,
) = RecFrameCache.render(cv, st, c, tf, infoTf)

/** 按可用宽度把过长歌词折成多行（中文按字、英文优先在空格断），放不下才省略。 */
private fun wrapRecLines(text: String, p: Paint, maxW: Float, maxLines: Int): List<String> {
    if (text.isBlank()) return emptyList()
    if (p.measureText(text) <= maxW) return listOf(text)
    val out = ArrayList<String>(maxLines)
    var rest = text
    while (rest.isNotEmpty()) {
        if (out.size == maxLines - 1 || p.measureText(rest) <= maxW) {
            out.add(if (p.measureText(rest) <= maxW) rest else ellipsizeRec(rest, p, maxW))
            break
        }
        var lo = 0
        var hi = rest.length
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (p.measureText(rest.substring(0, mid)) <= maxW) lo = mid else hi = mid - 1
        }
        var cut = lo.coerceAtLeast(1)
        val head = rest.substring(0, cut)
        val sp = head.lastIndexOf(' ')
        if (sp > cut / 2 && sp > 0) cut = sp
        out.add(rest.substring(0, cut).trimEnd())
        rest = rest.substring(cut).trimStart()
    }
    return out
}

private fun ellipsizeRec(text: String, p: Paint, maxW: Float): String {
    if (p.measureText(text) <= maxW) return text
    var lo = 0
    var hi = text.length
    while (lo < hi) {
        val mid = (lo + hi + 1) / 2
        if (p.measureText(text.substring(0, mid) + "…") <= maxW) lo = mid else hi = mid - 1
    }
    return text.substring(0, lo) + "…"
}

/**
 * 26.12.57：逐字行换行后的一行几何。
 * [shift] = 全局字流累计宽度 − 行内局部 x，同一行内恒定，
 * 于是「字流进度边界」可以精确换算成该行屏幕上的 x。
 */
private data class RecWordRowGeom(
    val text: String,
    val width: Float,
    val shift: Float,
    /** 行内每个字组的局部起点与宽度，用来把过渡带精确限制在边界字内 */
    val starts: FloatArray,
    val widths: FloatArray,
)

/** 一个歌词块的静态排版几何；逐帧只换 shader 边界，几何全部复用。 */
private data class RecBlockGeom(
    val kind: Int = 0,               // 0 正文 1 间奏三点 2 制作信息
    val wordRows: List<RecWordRowGeom>? = null,
    val textRows: List<String>? = null,
    val transRows: List<String>? = null,
    val romanRows: List<String>? = null,
    val metaRows: List<String>? = null,
    val linePx: Float = 0f,
    val height: Float = 0f,
    /** 逐字行全部字组的总像素宽，用来把归一化 edge 换算成像素边界 */
    val totalW: Float = 0f,
    /** 与 WordLineText 的 weights 同源的归一化区间，每帧只查不重算 */
    val charStarts: FloatArray? = null,
    val charEnds: FloatArray? = null,
    /** 26.12.58：预存的逐字时间轴，每帧算边界不再 new 出几百个 CharFrame */
    val charBegins: LongArray? = null,
    val charEndsMs: LongArray? = null,
)

/**
 * 26.12.57：折行 / 字宽 / 换行位置每帧重算是录制卡顿的第二主因。
 * 这些内容只随歌词、字体、字号、字重、可用宽度变化，按 key 缓存后
 * 每帧只剩「算 shader 边界 + 每行一次 drawText」。
 */
private object RecLayoutCache {
    private val map = HashMap<Int, RecBlockGeom>(512)
    private var sig = ""

    fun clear() { map.clear(); sig = "" }

    /** 26.12.58：可见窗口的几何与高度补偿改成复用数组，避免每帧 2 个 HashMap */
    private val window = arrayOfNulls<RecBlockGeom>(64)
    private val offsets = FloatArray(64)
    fun prepare(
        sig: String, lo: Int, hi: Int, cur: Int, lineH: Float,
        build: (Int) -> RecBlockGeom,
    ): FloatArray {
        if (this.sig != sig) { map.clear(); this.sig = sig }
        val n = hi - lo + 1
        for (k in 0 until n) {
            val i = lo + k
            window[k] = map.getOrPut(i) { build(i) }
        }
        var acc = 0f
        for (k in cur - lo until n) {
            if (k >= 0) {
                offsets[k] = acc
                acc += ((window[k]?.height ?: lineH) - lineH).coerceAtLeast(0f)
            }
        }
        acc = 0f
        for (k in (cur - lo - 1) downTo 0) {
            acc -= ((window[k]?.height ?: lineH) - lineH).coerceAtLeast(0f)
            offsets[k] = acc
        }
        return offsets
    }
    fun geom(lo: Int, i: Int): RecBlockGeom? = window.getOrNull(i - lo)
}

private fun recLayoutSig(
    st: RecFrameState, c: RecorderConfig, tf: Typeface?, maxW: Float, scale: Float,
): String = listOf(
    System.identityHashCode(st.word), System.identityHashCode(st.rows),
    System.identityHashCode(tf), c.fontMode, c.fontWeight, c.fontPath,
    c.lyricSizeSp, c.lyricSpacing, c.showTrans, c.lyricOffsetMs,
    (maxW * 2f).toInt(), (scale * 1000f).toInt(),
).joinToString("|")

/** 26.12.56：静态层只画封面，文字走马灯移到每帧动态绘制 */
private data class StaticKey(
    val coverId: Int,
    val infoRatio: Float,
    val coverScale: Float,
    val w: Int,
    val h: Int,
)

private object RecFrameCache {

    private var staticKey: StaticKey? = null
    private var staticBmp: Bitmap? = null
    // 26.12.57：只缓存「背景 + scrim + 封面」静态底图；歌词与走马灯每帧直接画。
    // 旧版缓存整帧、签名里塞了弹簧量化值，逐字扫光一帧一变导致整帧反复重绘（卡顿主因）。
    private var baseBmp: Bitmap? = null
    private var baseSig: String? = null

    private fun bitmap(old: Bitmap?, w: Int, h: Int): Bitmap {
        if (old != null && !old.isRecycled && old.width == w && old.height == h) return old
        if (old != null && !old.isRecycled) old.recycle()
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    }

    /** 26.12.57：静态底图签名 —— 只含影响背景 / 封面排版的因素 */
    private fun baseSig(st: RecFrameState, c: RecorderConfig, w: Int, h: Int): String = listOf(
        c.infoRatio, c.infoSizeSp, c.coverScale, c.customCoverPath,
        System.identityHashCode(st.cover), w, h,
    ).joinToString("|")

    @Synchronized
    fun render(
        cv: Canvas, st: RecFrameState, c: RecorderConfig,
        tf: Typeface?, infoTf: Typeface?,
    ) {
        val w = cv.width
        val h = cv.height
        if (w <= 0 || h <= 0) return
        RecFrameStats.frames++
        val sig = baseSig(st, c, w, h)
        val cached = baseBmp
        if (cached != null && !cached.isRecycled &&
            cached.width == w && cached.height == h && sig == baseSig
        ) {
            RecFrameStats.reused++
        } else {
            val target = bitmap(cached, w, h)
            val cvs = Canvas(target)
            val scale = h / 1080f
            val pad = 28f * scale
            drawStaticBackdrop(cvs, st, c, w.toFloat(), h.toFloat(), scale, pad)
            baseBmp = target
            baseSig = sig
            RecLayoutCache.clear()
        }
        cv.drawBitmap(baseBmp!!, 0f, 0f, null)
        // 26.12.57：这两层是时间轴驱动的，每帧直接画（各只有 1 次全屏底图 + 文字）
        drawNativeInfoText(cv, st, c, infoTf, w.toFloat(), h.toFloat(), 28f * h / 1080f, h / 1080f)
        val infoW = (w * c.infoRatio.coerceIn(0.18f, 0.60f)).coerceAtMost(w * 0.60f)
        drawNativeLyrics(
            cv, st, c, tf, infoW + 28f * h / 1080f,
            (w - infoW - 56f * h / 1080f).coerceAtLeast(60f), h * 0.5f, h.toFloat(), h / 1080f,
        )
    }

    /** 静态层：只画左侧封面，背景透明，整首歌只生成一次。 */
    private fun infoBitmap(
        st: RecFrameState, c: RecorderConfig, w: Int, h: Int,
    ): Bitmap {
        val key = StaticKey(
            coverId = System.identityHashCode(st.cover),
            infoRatio = c.infoRatio,
            coverScale = c.coverScale,
            w = w,
            h = h,
        )
        val old = staticBmp
        if (old != null && !old.isRecycled && staticKey == key) return old
        val b = bitmap(old, w, h)
        b.eraseColor(Color.TRANSPARENT)
        val cv = Canvas(b)
        val scale = h / 1080f
        val pad = 28f * scale
        // 26.12.55：唯一一套画面 —— 横屏播放器 CoverPane 的左栏
        drawNativeCover(cv, st, c, w.toFloat(), h.toFloat(), pad, scale)
        staticBmp = b
        staticKey = key
        return b
    }

    /** 26.12.57：静态底图 —— 模糊封面 + go.scrim + 左栏封面，一次生成反复复用。 */
    private fun drawStaticBackdrop(
        cv: Canvas, st: RecFrameState, c: RecorderConfig,
        w: Float, h: Float, scale: Float, pad: Float,
    ) {
        val base = makeBackdrop(st.cover, w.toInt(), h.toInt())
        if (base == null) {
            val gp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, w, h,
                    Color.rgb(250, 246, 244), Color.rgb(232, 228, 232), Shader.TileMode.CLAMP,
                )
            }
            cv.drawRect(0f, 0f, w, h, gp)
        } else {
            cv.drawBitmap(base, 0f, 0f, null)
        }
        val scrim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(168, 249, 246, 244)
        }
        cv.drawRect(0f, 0f, w, h, scrim)
        cv.drawBitmap(infoBitmap(st, c, w.toInt(), h.toInt()), 0f, 0f, null)
    }

    private var backCoverId = 0
    private var backW = 0
    private var backH = 0
    private var backBmp: Bitmap? = null

    /**
     * 26.11.33：背景只有一张专辑封面。
     * 以同一个缩放系数把封面等比放大到铺满输出（center-crop），只裁掉边缘，
     * 不拉伸、不变形、不留纯色边；整帧只做一次轻微盒式模糊。
     * 全程只有一次 drawBitmap：没有第二张图、没有缩略糊层、没有 contain 小图。
     */
    private fun makeBackdrop(cover: Bitmap?, w: Int, h: Int): Bitmap? {
        if (cover == null || cover.isRecycled || w <= 0 || h <= 0) return null
        val id = System.identityHashCode(cover)
        if (backCoverId == id && backW == w && backH == h &&
            backBmp != null && !backBmp!!.isRecycled
        ) return backBmp
        val flat = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(flat)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val scale = max(w.toFloat() / cover.width, h.toFloat() / cover.height)
        val dw = cover.width * scale
        val dh = cover.height * scale
        // 唯一一次 drawBitmap：等比缩放，长边/短边同系数，超出的部分裁掉
        cv.drawBitmap(
            cover, null,
            RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f), p,
        )
        val out = blurSmall(flat, 3)
        flat.recycle()
        // 极淡暗渐变只保证文字可读，不引入任何第二张图
        val shade = Paint(Paint.ANTI_ALIAS_FLAG)
        shade.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            Color.argb(0, 0, 0, 0), Color.argb(46, 0, 0, 0), Shader.TileMode.CLAMP,
        )
        Canvas(out).drawRect(0f, 0f, w.toFloat(), h.toFloat(), shade)
        backBmp?.let { if (!it.isRecycled) it.recycle() }
        backBmp = out
        backCoverId = id
        backW = w
        backH = h
        return out
    }

    /** 小图上做水平 + 垂直盒式模糊；radius=1 即「略微模糊」。 */
    private fun blurSmall(src: Bitmap, radius: Int): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val tmp = IntArray(w * h)
        val r = radius.coerceIn(1, 8)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var sa = 0L; var sr = 0L; var sg = 0L; var sb = 0L; var n = 0
                for (k in -r..r) {
                    val xx = (x + k).coerceIn(0, w - 1)
                    val c = px[y * w + xx]
                    sa += ((c ushr 24) and 0xFF)
                    sr += ((c ushr 16) and 0xFF)
                    sg += ((c ushr 8) and 0xFF)
                    sb += (c and 0xFF)
                    n++
                }
                tmp[y * w + x] = ((sa / n).toInt() shl 24) + ((sr / n).toInt() shl 16) +
                    ((sg / n).toInt() shl 8) + (sb / n).toInt()
            }
        }
        for (y in 0 until h) {
            for (x in 0 until w) {
                var sa = 0L; var sr = 0L; var sg = 0L; var sb = 0L; var n = 0
                for (k in -r..r) {
                    val yy = (y + k).coerceIn(0, h - 1)
                    val c = tmp[yy * w + x]
                    sa += ((c ushr 24) and 0xFF)
                    sr += ((c ushr 16) and 0xFF)
                    sg += ((c ushr 8) and 0xFF)
                    sb += (c and 0xFF)
                    n++
                }
                px[y * w + x] = ((sa / n).toInt() shl 24) + ((sr / n).toInt() shl 16) +
                    ((sg / n).toInt() shl 8) + (sb / n).toInt()
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    /** 26.12.56：信息栏字号基准（按输出高度归一化） */
    private fun recInfoBase(c: RecorderConfig, h: Float): Float =
        c.infoSizeSp.toFloat().coerceIn(REC_INFO_MIN_SP.toFloat(), REC_INFO_MAX_SP.toFloat()) *
            (h / 1080f)

    /**
     * 26.12.56：专辑封面边长，可由 [RecorderConfig.coverScale] 调整。
     * 钳制在信息区宽度与画面高度内，放大时也不会盖住底部文字或溢出到右栏。
     */
    private fun recCoverSide(c: RecorderConfig, w: Float, h: Float, pad: Float, scale: Float): Float {
        val infoW = (w * c.infoRatio.coerceIn(0.18f, 0.60f)).coerceAtMost(w * 0.60f)
        val raw = min(infoW * 0.74f, h * 0.60f)
        val base = recInfoBase(c, h)
        return (raw * c.coverScale.coerceIn(REC_COVER_SCALE_MIN, REC_COVER_SCALE_MAX))
            .coerceAtLeast(40f)
            .coerceAtMost(min((infoW - pad * 2f).coerceAtLeast(40f), (h - base * 3.4f).coerceAtLeast(40f)))
    }

    /** 封面左上角 y：给下方歌名 / 歌手留出固定空间 */
    private fun recCoverTop(c: RecorderConfig, h: Float, pad: Float, side: Float, scale: Float): Float {
        val base = recInfoBase(c, h)
        return ((h - side) / 2f - h * 0.10f)
            .coerceIn(pad, (h - side - base * 3.4f).coerceAtLeast(pad))
    }

    /**
     * 26.12.55：唯一一套信息栏封面，几何对齐横屏播放器 CoverPane
     * （HigPlayer.kt 477–589）的大圆角封面。
     * 26.12.56：删除星标 / 更多两个圆钮，封面大小可调。
     */
    private fun drawNativeCover(
        cv: Canvas, st: RecFrameState, c: RecorderConfig,
        w: Float, h: Float, pad: Float, scale: Float,
    ) {
        val infoW = (w * c.infoRatio.coerceIn(0.18f, 0.60f)).coerceAtMost(w * 0.60f)
        val side = recCoverSide(c, w, h, pad, scale)
        val cx = pad + (infoW - pad * 2f - side) / 2f
        val cy = recCoverTop(c, h, pad, side, scale)
        val rect = RectF(cx, cy, cx + side, cy + side)
        val radius = 16f * scale
        val cp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val bmp = st.cover
        if (bmp != null && !bmp.isRecycled) {
            val sh = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val m = android.graphics.Matrix()
            val k = max(side / bmp.width, side / bmp.height)
            m.setScale(k, k)
            m.postTranslate(cx + (side - bmp.width * k) / 2f, cy + (side - bmp.height * k) / 2f)
            sh.setLocalMatrix(m)
            cp.shader = sh
            cv.drawRoundRect(rect, radius, radius, cp)
        } else {
            cp.color = Color.rgb(214, 210, 214)
            cv.drawRoundRect(rect, radius, radius, cp)
        }
    }

    /**
     * 26.12.56：歌名 / 歌手文字（动态层）。超过信息栏宽度时按帧时间轴走马灯，
     * 短文本直接画；字体 / 字号 / 行距 / 字重仍由信息栏的独立配置决定。
     */
    private fun drawNativeInfoText(
        cv: Canvas, st: RecFrameState, c: RecorderConfig, infoTf: Typeface?,
        w: Float, h: Float, pad: Float, scale: Float,
    ) {
        val infoW = (w * c.infoRatio.coerceIn(0.18f, 0.60f)).coerceAtMost(w * 0.60f)
        val side = recCoverSide(c, w, h, pad, scale)
        val cy = recCoverTop(c, h, pad, side, scale)
        val base = recInfoBase(c, h)
        val spacing = c.infoSpacing.coerceIn(REC_SPACING_MIN, REC_SPACING_MAX)
        val gap = base * 0.75f * spacing
        // 26.12.56：圆钮已删，整条信息区宽度都给文字
        val maxTextW = (infoW - pad * 2f).coerceAtLeast(40f)
        val tp = recPaint(c.infoFontMode, c.infoWeight, infoTf).apply {
            textAlign = Paint.Align.LEFT
        }
        val ty = (cy + side + base * 1.55f).coerceAtMost(h - base * 2.4f)
        // 歌名：22sp SemiBold / go.on 的录制对应
        tp.textSize = base * 1.22f
        tp.color = Color.rgb(22, 20, 24)
        tp.isFakeBoldText = c.infoFontMode == "系统默认" && c.infoWeight >= 500
        drawMarqueeText(cv, st.song.title, tp, pad, ty, maxTextW, st.positionMs, scale)
        // 歌手：17sp / go.muted
        val ty2 = ty + gap + base * 0.42f
        tp.textSize = base * 0.86f
        tp.isFakeBoldText = false
        tp.color = Color.rgb(122, 118, 126)
        drawMarqueeText(cv, st.song.artist, tp, pad, ty2, maxTextW, st.positionMs + 600L, scale)
    }

    /**
     * Canvas 版 basicMarquee：静止 REC_MARQUEE_HOLD_MS 后向左匀速滚动，
     * 第二份文本紧跟其后补进右侧，滚满一个 span 无缝回到起点。
     * 用 [posMs] 作时钟，预览拖到任意时刻都是确定的一帧。
     */
    private fun drawMarqueeText(
        cv: Canvas, text: String, p: Paint,
        x: Float, y: Float, maxW: Float, posMs: Long, scale: Float,
    ) {
        val tw = p.measureText(text)
        if (tw <= maxW) {
            cv.drawText(text, x, y, p)
            return
        }
        val span = tw + maxW * 0.35f
        val speed = REC_MARQUEE_SPEED * scale
        val off = ((posMs - REC_MARQUEE_HOLD_MS).coerceAtLeast(0L) * speed) % span
        val th = p.textSize
        cv.save()
        cv.clipRect(x, y - th * 1.2f, x + maxW, y + th * 0.4f)
        cv.drawText(text, x - off, y, p)
        cv.drawText(text, x - off + span, y, p)
        cv.restore()
    }

    /** 26.12.56：平滑阶跃，与 HigPlayer.smoothstep 同形 */
    private fun recSmoothstep(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    /** 26.12.56：亮 / 暗两档之间插值，对应 HigPlayer.mixColor */
    private fun recMix(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.argb(
            (android.graphics.Color.alpha(a) + (android.graphics.Color.alpha(b) - android.graphics.Color.alpha(a)) * k).toInt(),
            (android.graphics.Color.red(a) + (android.graphics.Color.red(b) - android.graphics.Color.red(a)) * k).toInt(),
            (android.graphics.Color.green(a) + (android.graphics.Color.green(b) - android.graphics.Color.green(a)) * k).toInt(),
            (android.graphics.Color.blue(a) + (android.graphics.Color.blue(b) - android.graphics.Color.blue(a)) * k).toInt(),
        )
    }

    /**
     * 26.12.56：字内分段绘制（对应 HigPlayer.drawBand）。
     * 同一个字形按 [from,to] 裁切上色，各段不重叠、不是背景条。
     */
    /**
     * 26.12.58：逐字扫光的**显式三段**版。
     *
     * 26.12.57 把「左亮 / 过渡 / 右暗」编码成一条 CLAMP 的 LinearGradient，
     * 依赖 shader 在端点外复制首/末色。实测部分 ROM 的 Canvas.drawText + shader
     * 并不按 CLAMP 语义铺满字形（已扫过侧仍是灰），于是出现「整句都灰、
     * 句末才黑一下又变灰」。现在不再猜 shader 行为：
     *   1) 整行先画 dark（未扫过＝灰）
     *   2) clip 到 [0, bnd-half)，画 bright（已扫过＝**黑**）
     *   3) 只在边界字内窄带 clip，画 10 档渐变（软过渡）
     * 三段互不重叠，颜色由 p.color 直接决定，与 shader 的平铺模式无关。
     * 每行最多 3 次 drawText + 2 组 save/clip/restore（旧版 827 次 Canvas 操作）。
     */
    private fun drawWordRows(
        cv: Canvas, rows: List<RecWordRowGeom>, p: Paint,
        x: Float, y: Float, linePx: Float,
        edgePx: Float, dark: Int, bright: Int,
    ) {
        val th = p.textSize
        for (r in rows.indices) {
            val row = rows[r]
            val ry = y + r * linePx
            val bnd = edgePx - row.shift       // 亮/暗边界的行内 x
            // 底层：整行未扫过色
            p.shader = null
            p.color = dark
            cv.drawText(row.text, x, ry, p)
            if (bnd <= 0f || row.width <= 0f) continue
            // 过渡带限制在边界所在的那个字内（同 WordLineText 的 minOf）
            var half = 0.5f
            for (k in row.starts.indices) {
                if (bnd >= row.starts[k] && bnd < row.starts[k] + row.widths[k]) {
                    val wch = row.widths[k]
                    val inWord = bnd - row.starts[k]
                    half = minOf(wch * 0.14f, inWord, wch - inWord).coerceAtLeast(0.5f)
                    break
                }
            }
            val lo = (bnd - half).coerceIn(0f, row.width)
            val hi = (bnd + half).coerceIn(0f, row.width)
            // ② 已扫过区：纯 bright，clip 明确，绝不依赖渐变端点复制
            if (lo > 0f) {
                cv.save()
                cv.clipRect(x, ry - th * 1.2f, x + lo, ry + th * 0.4f)
                p.color = bright
                cv.drawText(row.text, x, ry, p)
                cv.restore()
            }
            // ③ 软过渡带：10 档 shader 只在窄带内生效
            if (hi > lo) {
                val g0 = x + lo
                val g1 = x + hi
                val cols = recGradientColors(bright, dark)
                cv.save()
                cv.clipRect(g0, ry - th * 1.2f, g1, ry + th * 0.4f)
                p.shader = LinearGradient(
                    g0, 0f, g1, 0f, cols, REC_GRADIENT_POS, Shader.TileMode.CLAMP,
                )
                cv.drawText(row.text, x, ry, p)
                cv.restore()
                p.shader = null
            }
        }
        p.shader = null
    }

    /** 10 档软过渡的色表：只随 alpha 变，按 alpha 量化缓存，避免每帧新建数组。 */
    private val REC_GRADIENT_POS = FloatArray(12) { i -> i / 11f }
    private var gradAlphaKey = -1
    private var gradColors = IntArray(12)
    private fun recGradientColors(bright: Int, dark: Int): IntArray {
        val key = Color.alpha(bright) * 256 + Color.alpha(dark)
        if (key != gradAlphaKey) {
            gradColors[0] = bright
            for (k in 0 until 10) {
                gradColors[k + 1] = recMix(bright, dark, recSmoothstep((k + 0.5f) / 10f))
            }
            gradColors[11] = dark
            gradAlphaKey = key
        }
        return gradColors
    }

    /** 26.11.92 前奏 / 间奏三点：灰→黑逐个、间距收拢、段尾淡出 */
    private fun drawInterludeDots(
        cv: Canvas, line: WordLine, posMs: Long, x: Float, y: Float,
        base: Float, scale: Float, alpha: Float,
    ) {
        val dur = line.durMs.coerceAtLeast(1L)
        val t = ((posMs - line.startMs).toFloat() / dur).coerceIn(0f, 1f)
        val envelope = recSmoothstep(t / 0.14f) * (1f - recSmoothstep((t - 0.86f) / 0.14f))
        val spread = 8f * scale * envelope
        val scan = recSmoothstep((t - 0.14f) / 0.58f)
        val fade = 1f - recSmoothstep((t - 0.88f) / 0.12f)
        val gray = Color.argb((255 * 0.55f * alpha * fade).toInt(), 122, 118, 126)
        val ink = Color.argb((255 * alpha * fade).toInt(), 20, 18, 22)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (k in 0 until 3) {
            p.color = if (scan >= (k + 1) / 3f) ink else gray
            cv.drawCircle(x + base * 0.22f + k * (base * 0.22f + spread), y - base * 0.25f,
                base * 0.075f * scale.coerceAtLeast(0.2f), p)
        }
    }

    /** 26.12.57：一个歌词块的静态排版 —— 只算一次，之后每帧复用。 */
    private fun recBuildBlock(
        st: RecFrameState, c: RecorderConfig, tf: Typeface?,
        i: Int, lw: Float, base: Float, scale: Float,
    ): RecBlockGeom {
        val p = recPaint(c.fontMode, c.fontWeight, tf).apply { textAlign = Paint.Align.LEFT }
        val line = st.word?.lines?.getOrNull(i)
        val row = st.rows.getOrNull(i)
        val linePx = base * LYRIC_LINE_HEIGHT_RATIO
        if (line?.breakKind == 1) return RecBlockGeom(kind = 1, linePx = linePx, height = linePx)
        if (line?.meta == true) {
            p.textSize = (base * 0.46f).coerceIn(10f * scale, 16f * scale)
            val mr = wrapRecLines(line.text, p, lw, 3)
            return RecBlockGeom(
                kind = 2, metaRows = mr, linePx = p.textSize * 1.3f,
                height = mr.size * p.textSize * 1.3f,
            )
        }
        p.textSize = base
        val wordTiming = st.word?.hasWordTiming == true && line != null
        var wordRows: List<RecWordRowGeom>? = null
        var textRows: List<String>? = null
        var totalW = 0f
        if (wordTiming) {
            // 26.12.57：逐字行也自动换行 —— 对齐 HigPlayer.WordLineText 的 places：
            // 字组按测量宽度顺序排，x>0 且放不下就另起一行，而不是把尾部截掉。
            val chars = line!!.chars
            val ws = FloatArray(chars.size) { p.measureText(chars[it].text) }
            totalW = ws.sum().coerceAtLeast(1e-6f)
            val out = ArrayList<RecWordRowGeom>()
            var sb = StringBuilder()
            var starts = ArrayList<Float>()
            var widths = ArrayList<Float>()
            var x = 0f
            var cum = 0f
            var shift = 0f
            var rowFirst = true
            fun flush() {
                if (sb.isEmpty()) return
                out += RecWordRowGeom(
                    text = sb.toString(), width = x, shift = shift,
                    starts = starts.toFloatArray(), widths = widths.toFloatArray(),
                )
            }
            for (k in chars.indices) {
                val cw = ws[k]
                if (x > 0f && x + cw > lw && lw > 0f) {
                    flush()
                    x = 0f
                    sb = StringBuilder()
                    starts = ArrayList()
                    widths = ArrayList()
                    rowFirst = true
                }
                if (rowFirst) { shift = cum - x; rowFirst = false }
                starts += x
                widths += cw
                sb.append(chars[k].text)
                x += cw
                cum += cw
            }
            flush()
            wordRows = out
        } else {
            val txt = line?.text ?: row?.text.orEmpty()
            textRows = wrapRecLines(txt, p, lw, 6)
        }
        val n = (wordRows?.size ?: textRows?.size ?: 1).coerceAtLeast(1)
        var height = n * linePx
        var transRows: List<String>? = null
        var romanRows: List<String>? = null
        val tr = line?.trans ?: row?.trans
        if (c.showTrans && !tr.isNullOrBlank()) {
            p.textSize = (base * 0.50f).coerceIn(10f * scale, 18f * scale)
            transRows = wrapRecLines(tr, p, lw, 3)
            height += 4f * scale + transRows.size * p.textSize * 1.2f
        }
        if (!line?.roman.isNullOrBlank()) {
            p.textSize = (base * 0.42f).coerceIn(9f * scale, 15f * scale)
            romanRows = wrapRecLines(line!!.roman!!, p, lw, 3)
            height += 3f * scale + romanRows.size * p.textSize * 1.2f
        }
        var cStarts: FloatArray? = null
        var cEnds: FloatArray? = null
        var cBegins: LongArray? = null
        var cEndsMs: LongArray? = null
        if (wordRows != null) {
            val all = wordRows.flatMap { it.widths.asIterable() }
            var sum = 0f
            for (v in all) sum += v
            sum = sum.coerceAtLeast(1e-6f)
            cStarts = FloatArray(all.size)
            cEnds = FloatArray(all.size)
            var a = 0f
            for (k in all.indices) {
                cStarts[k] = a / sum
                a += all[k]
                cEnds[k] = a / sum
            }
            // 26.12.58：与 frameAt 完全同式的 effEnd（durMs>0 用 endMs，否则取下一字 start）
            val cs = line!!.chars
            cBegins = LongArray(cs.size) { cs[it].startMs }
            cEndsMs = LongArray(cs.size) { i ->
                val c = cs[i]
                if (c.durMs > 0) c.endMs
                else (cs.getOrNull(i + 1)?.startMs ?: (c.startMs + 120L))
                    .coerceAtLeast(c.startMs + 1)
            }
        }
        return RecBlockGeom(
            kind = 0, wordRows = wordRows, textRows = textRows,
            transRows = transRows, romanRows = romanRows,
            linePx = linePx, height = height, totalW = totalW,
            charStarts = cStarts, charEnds = cEnds,
            charBegins = cBegins, charEndsMs = cEndsMs,
        )
    }

    /**
     * 26.12.58：与 WordLyricParser.frameAt 完全同式的边界计算，
     * 但只读预存数组、不 new 任何 CharFrame —— 25 行 × 20 字原来每帧要造 500 个对象。
     */
    private fun recWordEdge(g: RecBlockGeom, posMs: Long): Float {
        val begins = g.charBegins ?: return -0.02f
        val endsMs = g.charEndsMs ?: return -0.02f
        val starts = g.charStarts ?: return -0.02f
        val ends = g.charEnds ?: return -0.02f
        var act = -1
        var lastSung = -1
        var prog = 0f
        for (k in begins.indices) {
            if (posMs >= begins[k]) {
                if (posMs >= endsMs[k]) lastSung = k
                else if (act < 0) {
                    act = k
                    prog = ((posMs - begins[k]).toFloat() /
                        (endsMs[k] - begins[k]).coerceAtLeast(1L)).coerceIn(0f, 1f)
                }
            }
        }
        return when {
            act >= 0 && act < starts.size ->
                starts[act] + (ends[act] - starts[act]) * prog
            lastSung == begins.lastIndex -> 1.02f
            lastSung >= 0 && lastSung < ends.size -> ends[lastSung]
            else -> -0.02f
        }
    }

    /**
     * 26.12.56：歌词区**完全继承** HigPlayer.WordLyricsList 的界面排版：
     * 逐字扫光、制作信息小字、前奏间奏三点、译文 / 罗马音字号与间距、
     * 0.32 / 1.0 两档 alpha 与行级交叉淡化，每行位移来自解析弹簧行波纹。
     *
     * 26.12.57：**过长歌词自动换行**（逐字行按字组换行、行级 / 译文 / 罗马音折行），
     * 并按每个块的实际高度递推 y，换行后不会与下一句重叠；
     * 逐字扫光改为每行一次 drawText，几何走 [RecLayoutCache]。
     */
    private fun drawNativeLyrics(
        cv: Canvas, st: RecFrameState, c: RecorderConfig, tf: Typeface?,
        lx: Float, lw: Float, centerY: Float, h: Float, scale: Float,
    ) {
        val w = st.word
        val rows = st.rows
        val lines = w?.lines
        if (rows.isEmpty() && lines.isNullOrEmpty()) return
        val half = recLyricHalf(h, c)
        val lineH = recLineH(h, c)
        val scroll = recScrollAt(st, c, c.lyricOffsetMs, half, lineH)
        val pos = scroll.pos
        val base = c.lyricSizeSp.toFloat()
            .coerceIn(REC_LYRIC_MIN_SP.toFloat(), REC_LYRIC_MAX_SP.toFloat()) * scale
        val lp = recPaint(c.fontMode, c.fontWeight, tf).apply { textAlign = Paint.Align.LEFT }
        lp.textSize = base
        lp.isFakeBoldText = c.fontMode == "系统默认" && c.fontWeight >= 600
        val posMs = st.positionMs - c.lyricOffsetMs
        val wordTiming = w?.hasWordTiming == true
        val active = w?.activeIndex(posMs) ?: -1
        val hlFrom = kotlin.math.floor(pos).toInt()
        val hlTo = kotlin.math.ceil(pos).toInt()
        val hlT = scroll.progress
        val lo = (hlFrom - half - 1).coerceAtLeast(0)
        val hi = (hlTo + half + 1).coerceAtMost((lines?.size ?: rows.size) - 1)
        if (lo > hi) return
        // 26.12.58：可见窗口几何与高度补偿走复用数组，零 HashMap / 零 String
        val sig = recLayoutSig(st, c, tf, lw, scale)
        val extra = RecLayoutCache.prepare(sig, lo, hi, hlFrom, lineH) { i ->
            recBuildBlock(st, c, tf, i, lw, base, scale)
        }
        val on = Color.rgb(20, 18, 22)
        for (i in lo..hi) {
            val g = RecLayoutCache.geom(lo, i) ?: continue
            val waveIdx = i - (hlFrom - half)
            val wave = scroll.lines.getOrNull(waveIdx) ?: 0f
            val k = i - lo
            val y = centerY + (i - pos) * lineH +
                (if (k in extra.indices) extra[k] else 0f) + wave
            if (y < -g.height - lineH * 2f || y > h + lineH * 2f) continue
            // 26.12.58：正在逐字扫光的行必须拿满 alpha，否则 bright 也只是一档灰，
            // 就会出现「整句都灰、句末才黑一下又立刻变灰」。activeIndex 与逐字
            // 时间轴偶有偏差时，以「本行确有 ACTIVE 字」为准兜底。
            val scanning = g.charBegins?.let { bb ->
                val ee = g.charEndsMs
                ee != null && bb.indices.any { k ->
                    posMs >= bb[k] && posMs < ee[k]
                }
            } ?: false
            val alpha = if (wordTiming || g.kind == 1) {
                if (active == i || scanning) 1f else 0.32f
            } else {
                val f = if (i == hlFrom) 1f - hlT else 0f
                val t = if (i == hlTo) hlT else 0f
                0.32f + 0.68f * (f + t).coerceIn(0f, 1f)
            }
            val dark = Color.argb((255 * alpha * 0.32f).toInt().coerceIn(0, 255),
                Color.red(on), Color.green(on), Color.blue(on))
            val bright = Color.argb((255 * alpha).toInt().coerceIn(0, 255),
                Color.red(on), Color.green(on), Color.blue(on))
            when (g.kind) {
                1 -> lines?.getOrNull(i)?.let {
                    drawInterludeDots(cv, it, posMs, lx, y, base, scale, alpha)
                }
                2 -> {
                    lp.textSize = (base * 0.46f).coerceIn(10f * scale, 16f * scale)
                    lp.isFakeBoldText = false
                    lp.color = Color.argb((255 * 0.6f).toInt(), 122, 118, 126)
                    var my = y
                    for (m in g.metaRows.orEmpty()) {
                        cv.drawText(m, lx, my, lp); my += g.linePx
                    }
                }
                else -> {
                    var ly = y
                    val wr0 = g.wordRows
                    if (wr0 != null) {
                        // 26.12.58：边界只读预存时间轴，零 CharFrame 分配
                        val edge = recWordEdge(g, posMs)
                        lp.textSize = base
                        lp.isFakeBoldText = c.fontMode == "系统默认" && c.fontWeight >= 600
                        drawWordRows(cv, wr0, lp, lx, y, g.linePx,
                            edge * g.totalW, dark, bright)
                        ly += wr0.size * g.linePx
                        lp.isFakeBoldText = c.fontMode == "系统默认" && c.fontWeight >= 600
                    } else {
                        lp.textSize = base
                        lp.color = bright
                        for (l in g.textRows.orEmpty()) {
                            cv.drawText(l, lx, ly, lp); ly += g.linePx
                        }
                    }
                    val trs = g.transRows
                    if (trs != null) {
                        ly += 4f * scale
                        lp.textSize = (base * 0.50f).coerceIn(10f * scale, 18f * scale)
                        lp.isFakeBoldText = false
                        lp.color = Color.argb((255 * alpha).toInt(), 122, 118, 126)
                        for (t in trs) {
                            cv.drawText(t, lx, ly, lp); ly += lp.textSize * 1.2f
                        }
                    }
                    val rms = g.romanRows
                    if (rms != null) {
                        ly += 3f * scale
                        lp.textSize = (base * 0.42f).coerceIn(9f * scale, 15f * scale)
                        lp.color = Color.argb((255 * alpha * 0.8f).toInt(), 122, 118, 126)
                        for (r in rms) {
                            cv.drawText(r, lx, ly, lp); ly += lp.textSize * 1.2f
                        }
                    }
                }
            }
        }
    }
}
