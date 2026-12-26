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

/** 26.12.14 的逐份权重：靠近当前句（rank）的那一份推得最多 */
private fun recScrollShares(n: Int, rank: Int, total: Float): FloatArray {
    val w = FloatArray(n) { j ->
        val d = abs(j - rank).toFloat() / n.toFloat()
        1f + 0.9f * (1f - d).coerceAtLeast(0f)
    }
    val sum = w.sum()
    val out = FloatArray(n)
    var acc = 0f
    for (k in 0 until n) {
        val v = if (k == n - 1) total - acc else total * w[k] / sum
        out[k] = v
        if (k < n - 1) acc += v
    }
    return out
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
    val wl = st.word?.lines
    val times: List<Long> = if (!wl.isNullOrEmpty()) wl.map { it.startMs }
    else st.rows.map { it.timeMs }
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
    if (idx >= times.lastIndex - half) {
        return RecScroll(idx.toFloat(), lines, 1f, false)
    }
    val start = times[idx].coerceAtLeast(0L)
    val dt = (t - start).toFloat()
    val n = half * 2 + 1
    val rank = half
    val shares = recScrollShares(n, rank, 1f)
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

/** 连续的「当前行位置」：只由时间轴决定，跳帧 / 重排 / 缓存都安全 */
private fun recLyricPos(
    st: RecFrameState, c: RecorderConfig, offsetMs: Long, half: Int, h: Float,
): Float = recScrollAt(st, c, offsetMs, half, recLineH(h, c)).pos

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
    private var fullBmp: Bitmap? = null
    private var fullSig: String? = null

    private fun bitmap(old: Bitmap?, w: Int, h: Int): Bitmap {
        if (old != null && !old.isRecycled && old.width == w && old.height == h) return old
        if (old != null && !old.isRecycled) old.recycle()
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    }

    /** 画面签名：高亮行、进度条像素桶、全部影响排版的配置；动态雨/雪再带上时间。 */
    private fun frameSig(
        st: RecFrameState, c: RecorderConfig, w: Int, h: Int,
        tf: Typeface?, infoTf: Typeface?,
    ): String {
        val posQ = (recLyricPos(
            st, c, c.lyricOffsetMs, recLyricHalf(h.toFloat(), c), h.toFloat(),
        ) * 24f).toInt()
        val sprQ = (recScrollAt(
            st, c, c.lyricOffsetMs, recLyricHalf(h.toFloat(), c),
            recLineH(h.toFloat(), c),
        ).lines[0] * 8f).toInt()
        // 26.12.56：歌名 / 歌手走马灯是时间驱动的，长文本时给帧签名一个
        // 40ms 量化桶；短文本保持整帧复用（走马灯偏移恒为 0）。
        val marquee = if (st.song.title.length > 10 || st.song.artist.length > 10)
            (st.positionMs / 40L).toString() else ""
        return listOf(
            posQ, sprQ, c.lyricSizeSp, c.lyricSpacing, c.fontWeight,
            c.infoSizeSp, c.infoSpacing, c.infoFontMode, c.infoWeight, c.infoFontPath,
            c.showTrans, c.lyricOffsetMs, c.infoRatio, c.fontMode, c.fontPath,
            c.customCoverPath, c.coverScale, marquee,
            System.identityHashCode(tf), System.identityHashCode(infoTf),
            System.identityHashCode(st.cover),
            st.rows.size, st.song.title, w, h,
        ).joinToString("|")
    }

    @Synchronized
    fun render(
        cv: Canvas, st: RecFrameState, c: RecorderConfig,
        tf: Typeface?, infoTf: Typeface?,
    ) {
        val w = cv.width
        val h = cv.height
        if (w <= 0 || h <= 0) return
        RecFrameStats.frames++
        val sig = frameSig(st, c, w, h, tf, infoTf)
        val cached = fullBmp
        if (cached != null && !cached.isRecycled &&
            cached.width == w && cached.height == h && sig == fullSig
        ) {
            cv.drawBitmap(cached, 0f, 0f, null)
            RecFrameStats.reused++
            return
        }
        val target = bitmap(cached, w, h)
        drawFull(Canvas(target), st, c, tf, infoTf, w.toFloat(), h.toFloat())
        cv.drawBitmap(target, 0f, 0f, null)
        fullBmp = target
        fullSig = sig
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

    private fun drawFull(
        cv: Canvas, st: RecFrameState, c: RecorderConfig,
        tf: Typeface?, infoTf: Typeface?, w: Float, h: Float,
    ) {
        val scale = h / 1080f
        val pad = 28f * scale
        // 26.12.56：背景固定继承 HigPlayerRoot —— 等比放大的模糊封面 + go.scrim，
        // 没有雨季 / 雪天 / 高斯模糊三选一，也不再有 GL 雨滴与粒子层。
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
        // 26.12.55：对应 HigPlayerRoot 的 go.scrim —— 模糊封面上叠一层浅色，
        // 字用深色；截图里的米白/浅粉底与黑灰字就是这么来的。
        val scrim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(168, 249, 246, 244)
        }
        cv.drawRect(0f, 0f, w, h, scrim)
        cv.drawBitmap(infoBitmap(st, c, w.toInt(), h.toInt()), 0f, 0f, null)
        // 26.12.56：歌名 / 歌手过长走马灯，按帧时间轴驱动（静态层只留封面）
        drawNativeInfoText(cv, st, c, infoTf, w, h, pad, scale)
        val infoW = (w * c.infoRatio.coerceIn(0.18f, 0.60f)).coerceAtMost(w * 0.60f)
        // 26.12.55：唯一一套歌词 —— 横屏播放器 WordLyricsList 的大字左对齐列
        drawNativeLyrics(
            cv, st, c, tf, infoW + pad,
            (w - infoW - pad * 2f).coerceAtLeast(60f), h * 0.5f, h, scale,
        )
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
    private fun drawBandText(
        cv: Canvas, p: Paint, text: String,
        x: Float, y: Float, from: Float, to: Float, color: Int,
    ) {
        if (to <= from) return
        val th = p.textSize
        cv.save()
        cv.clipRect(x + from, y - th * 1.2f, x + to, y + th * 0.4f)
        p.color = color
        cv.drawText(text, x, y, p)
        cv.restore()
    }

    /** 逐字歌词的一行：frameAt 两档明暗 + 字内滚动式擦亮（软过渡带 10 档） */
    private fun drawWordLine(
        cv: Canvas, line: WordLine, posMs: Long, p: Paint,
        x: Float, y: Float, maxW: Float, alpha: Float, scale: Float,
    ) {
        val frames = WordLyricParser.frameAt(line, posMs)
        if (frames.isEmpty()) return
        val widths = FloatArray(frames.size) { p.measureText(frames[it].char.text) }
        val total = widths.sum().coerceAtLeast(1e-6f)
        val starts = FloatArray(frames.size)
        val ends = FloatArray(frames.size)
        var acc = 0f
        for (i in frames.indices) {
            starts[i] = acc / total
            acc += widths[i]
            ends[i] = acc / total
        }
        val active = frames.indexOfFirst { it.phase == CharPhase.ACTIVE }
        val lastSung = frames.indexOfLast { it.phase == CharPhase.SUNG }
        val edge = when {
            active >= 0 -> starts[active] + (ends[active] - starts[active]) * frames[active].progress
            lastSung == frames.lastIndex -> 1.02f
            lastSung >= 0 -> ends[lastSung]
            else -> -0.02f
        }
        val on = Color.rgb(20, 18, 22)
        val dark = Color.argb((255 * alpha * 0.32f).toInt().coerceIn(0, 255),
            android.graphics.Color.red(on), android.graphics.Color.green(on), android.graphics.Color.blue(on))
        val bright = Color.argb((255 * alpha).toInt().coerceIn(0, 255),
            android.graphics.Color.red(on), android.graphics.Color.green(on), android.graphics.Color.blue(on))
        var cx = x
        for (i in frames.indices) {
            val wch = widths[i]
            if (cx + wch > x + maxW) break
            val span = (ends[i] - starts[i]).coerceAtLeast(1e-6f)
            val pr = ((edge - starts[i]) / span).coerceIn(0f, 1f)
            when {
                pr <= 0f -> drawBandText(cv, p, frames[i].char.text, cx, y, 0f, wch, dark)
                pr >= 1f -> drawBandText(cv, p, frames[i].char.text, cx, y, 0f, wch, bright)
                else -> {
                    val px = wch * pr
                    val half = minOf(wch * 0.14f, px, wch - px)
                    val lo = px - half
                    val hi = px + half
                    drawBandText(cv, p, frames[i].char.text, cx, y, 0f, lo, bright)
                    for (k in 0 until 10) {
                        val aa = lo + (hi - lo) * k / 10f
                        val bb = lo + (hi - lo) * (k + 1) / 10f
                        drawBandText(
                            cv, p, frames[i].char.text, cx, y, aa, bb,
                            recMix(bright, dark, recSmoothstep((k + 0.5f) / 10f)),
                        )
                    }
                    drawBandText(cv, p, frames[i].char.text, cx, y, hi, wch, dark)
                }
            }
            cx += wch
        }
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

    /**
     * 26.12.56：歌词区**完全继承** HigPlayer.WordLyricsList 的界面排版：
     * 逐字扫光、制作信息小字、前奏间奏三点、译文 / 罗马音字号与间距、
     * 0.32 / 1.0 两档 alpha 与行级交叉淡化，每行位移来自解析弹簧行波纹。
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
        // 26.12.56：滚动动画继承播放器弹簧场；底部无行可滚时 animate=false
        val scroll = recScrollAt(st, c, c.lyricOffsetMs, half, lineH)
        val pos = scroll.pos
        val base = c.lyricSizeSp.toFloat()
            .coerceIn(REC_LYRIC_MIN_SP.toFloat(), REC_LYRIC_MAX_SP.toFloat()) * scale
        val lp = recPaint(c.fontMode, c.fontWeight, tf).apply { textAlign = Paint.Align.LEFT }
        val posMs = st.positionMs - c.lyricOffsetMs
        val wordTiming = w?.hasWordTiming == true
        val active = w?.activeIndex(posMs) ?: -1
        // 行级歌词：旧句淡出 / 新句淡入，随滚动进度连续过渡（26.12.5）
        val hlFrom = kotlin.math.floor(pos).toInt()
        val hlTo = kotlin.math.ceil(pos).toInt()
        val hlT = scroll.progress
        val lo = kotlin.math.floor(pos).toInt() - half - 1
        val hi = kotlin.math.ceil(pos).toInt() + half + 1
        val last = (lines?.size ?: rows.size) - 1
        for (i in lo.coerceAtLeast(0)..hi.coerceAtMost(last)) {
            val waveIdx = i - (kotlin.math.floor(pos).toInt() - half)
            val wave = scroll.lines.getOrNull(waveIdx) ?: 0f
            val y = centerY + (i - pos) * lineH + wave
            if (y < -lineH * 2f || y > h + lineH * 2f) continue
            val alpha = if (wordTiming || (lines?.getOrNull(i)?.breakKind == 1)) {
                if (active == i) 1f else 0.32f
            } else {
                val f = if (i == hlFrom) 1f - hlT else 0f
                val t = if (i == hlTo) hlT else 0f
                0.32f + 0.68f * (f + t).coerceIn(0f, 1f)
            }
            val line = lines?.getOrNull(i)
            if (line == null) {
                // 没有逐字模型时退回行级大字，仍用播放器的 alpha 规则
                lp.textSize = base
                lp.color = Color.argb((255 * alpha).toInt(), 20, 18, 22)
                lp.isFakeBoldText = c.fontMode == "系统默认" && c.fontWeight >= 600
                val ls = wrapRecLines(rows.getOrNull(i)?.text.orEmpty(), lp, lw, 3)
                var ly = y
                for (l in ls) { cv.drawText(l, lx, ly, lp); ly += base * 1.06f }
                val tr = rows.getOrNull(i)?.trans
                if (c.showTrans && !tr.isNullOrBlank()) {
                    lp.textSize = (base * 0.50f).coerceIn(10f * scale, 18f * scale)
                    lp.isFakeBoldText = false
                    lp.color = Color.argb((255 * alpha).toInt(), 122, 118, 126)
                    val tl = wrapRecLines(tr, lp, lw, 2)
                    var ty = ly + 4f * scale
                    for (t in tl) { cv.drawText(t, lx, ty, lp); ty += lp.textSize * 1.2f }
                }
                continue
            }
            when {
                line.breakKind == 1 -> drawInterludeDots(cv, line, posMs, lx, y, base, scale, alpha)
                line.meta -> {
                    lp.textSize = (base * 0.46f).coerceIn(10f * scale, 16f * scale)
                    lp.isFakeBoldText = false
                    lp.color = Color.argb((255 * 0.6f).toInt().coerceIn(0, 255), 122, 118, 126)
                    cv.drawText(ellipsizeRec(line.text, lp, lw), lx, y, lp)
                }
                else -> {
                    lp.textSize = base
                    lp.isFakeBoldText = c.fontMode == "系统默认" && c.fontWeight >= 600
                    var ly = y
                    if (wordTiming) {
                        drawWordLine(cv, line, posMs, lp, lx, ly, lw, alpha, scale)
                        ly += base * LYRIC_LINE_HEIGHT_RATIO
                    } else {
                        val ls = wrapRecLines(line.text, lp, lw, 3)
                        lp.color = Color.argb((255 * alpha).toInt(), 20, 18, 22)
                        for (l in ls) { cv.drawText(l, lx, ly, lp); ly += base * 1.06f }
                    }
                    if (c.showTrans && !line.trans.isNullOrBlank()) {
                        ly += 4f * scale
                        lp.textSize = (base * 0.50f).coerceIn(10f * scale, 18f * scale)
                        lp.isFakeBoldText = false
                        lp.color = Color.argb((255 * alpha).toInt(), 122, 118, 126)
                        cv.drawText(ellipsizeRec(line.trans!!, lp, lw), lx, ly, lp)
                        ly += lp.textSize * 1.2f
                    }
                    if (!line.roman.isNullOrBlank()) {
                        ly += 3f * scale
                        lp.textSize = (base * 0.42f).coerceIn(9f * scale, 15f * scale)
                        lp.color = Color.argb((255 * alpha * 0.8f).toInt(), 122, 118, 126)
                        cv.drawText(ellipsizeRec(line.roman!!, lp, lw), lx, ly, lp)
                    }
                }
            }
        }
    }
}
