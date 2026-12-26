package de.myocd.gomusic

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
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

/** 切行滚动时长：整列歌词在这段时间内滑到新位置，而不是硬切。 */
private const val REC_LYRIC_SCROLL_MS = 420f

/**
 * 连续的「当前行位置」（浮点行索引）。
 * 纯函数，只由时间轴决定：预览跳到任意时刻、帧重排、整帧缓存都安全。
 * 行切换后 REC_LYRIC_SCROLL_MS 内用 easeOutCubic 从上一行滑到本行，之后稳定停在整数行。
 */
fun recLyricPos(st: RecFrameState, offsetMs: Long): Float {
    val rows = st.rows
    if (rows.isEmpty()) return 0f
    val t = st.positionMs - offsetMs
    if (t < 0) return -1f
    var idx = -1
    for (i in rows.indices) {
        if (rows[i].timeMs >= 0 && rows[i].timeMs <= t) idx = i else break
    }
    if (idx < 0) return -1f
    val since = (t - rows[idx].timeMs.coerceAtLeast(0L)).toFloat()
    val a = (since / REC_LYRIC_SCROLL_MS).coerceIn(0f, 1f)
    val eased = 1f - (1f - a) * (1f - a) * (1f - a)
    return (idx - 1f + eased).coerceAtLeast(-1f)
}

/** 0–1 聚焦度：所在行 1、相邻行平滑衰减到 0，用来插值字号 / 透明度 / 粗细。 */
private fun recFocus(d: Float): Float {
    val x = (1f - abs(d)).coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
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

private data class StaticKey(
    val coverId: Int,
    val title: String,
    val artist: String,
    val album: String,
    val infoRatio: Float,
    val infoSizeSp: Int,
    val infoSpacing: Float,
    val infoFontMode: String,
    val infoWeight: Int,
    val infoFontPath: String,
    val infoTfId: Int,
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
        val posQ = (recLyricPos(st, c.lyricOffsetMs) * 24f).toInt()
        // 雨季 / 雪天都是逐帧动画，禁用整帧复用；左侧信息静态层仍然复用。
        val dynamic = when (c.bgMode) {
            "雨季", "雪天" -> st.positionMs.toString()
            else -> ""
        }
        return listOf(
            posQ, c.bgMode, c.lyricSizeSp, c.lyricSpacing, c.fontWeight,
            c.infoSizeSp, c.infoSpacing, c.infoFontMode, c.infoWeight, c.infoFontPath,
            c.showTrans, c.lyricOffsetMs, c.infoRatio, c.fontMode, c.fontPath,
            c.customCoverPath,
            System.identityHashCode(tf), System.identityHashCode(infoTf),
            System.identityHashCode(st.cover),
            st.rows.size, st.song.title, w, h, dynamic,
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

    /** 静态层：只画左侧封面与歌曲信息，背景透明，整首歌只生成一次。 */
    private fun infoBitmap(
        st: RecFrameState, c: RecorderConfig, infoTf: Typeface?, w: Int, h: Int,
    ): Bitmap {
        val key = StaticKey(
            coverId = System.identityHashCode(st.cover),
            title = st.song.title,
            artist = st.song.artist,
            album = st.song.album,
            infoRatio = c.infoRatio,
            infoSizeSp = c.infoSizeSp,
            infoSpacing = c.infoSpacing,
            infoFontMode = c.infoFontMode,
            infoWeight = c.infoWeight,
            infoFontPath = c.infoFontPath,
            infoTfId = System.identityHashCode(infoTf),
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
        drawNativeInfo(cv, st, c, infoTf, w.toFloat(), h.toFloat(), pad, scale)
        staticBmp = b
        staticKey = key
        return b
    }

    /**
     * 只判断 GL 是否交回空帧。专辑封面本身可能大面积同色（米色底插画），
     * 旧版按「5x5 采样亮度差 < 4」判纯色会把正常雨景误丢，只剩一块背景色。
     */
    private fun isBlankGl(b: Bitmap): Boolean {
        if (b.isRecycled || b.width < 2 || b.height < 2) return true
        val w = b.width
        val h = b.height
        var visible = 0
        for (j in 0 until 5) {
            for (i in 0 until 5) {
                val c = b.getPixel(i * (w - 1) / 4, j * (h - 1) / 4)
                if (((c ushr 24) and 0xFF) > 8) visible++
            }
        }
        return visible < 7
    }

    private fun lum(c: Int): Float =
        0.299f * ((c ushr 16) and 0xFF) + 0.587f * ((c ushr 8) and 0xFF) + 0.114f * (c and 0xFF)

    /** GL 读回均匀灰板 / 纯色覆盖时丢弃，保留已经画好的封面底。 */
    private fun isBadGl(gl: Bitmap, base: Bitmap): Boolean {
        var sum = 0f; var sum2 = 0f; var diff = 0f; var n = 0
        for (j in 0 until 5) {
            for (i in 0 until 5) {
                val x = i * (gl.width - 1) / 4
                val y = j * (gl.height - 1) / 4
                val a = lum(gl.getPixel(x, y))
                val b = lum(base.getPixel(min(x, base.width - 1), min(y, base.height - 1)))
                sum += a; sum2 += a * a; diff += abs(a - b); n++
            }
        }
        val mean = sum / n
        val variance = (sum2 / n - mean * mean).coerceAtLeast(0f)
        return variance < 9f && diff / n > 18f
    }


    /** GL 输出整屏灰板 / 纯色覆盖：与封面底平均颜色明显不符时丢弃，绝不盖住背景。 */
    private fun isGrayPlate(gl: Bitmap, base: Bitmap): Boolean {
        var dr = 0f; var dg = 0f; var db = 0f; var n = 0
        for (j in 0 until 5) {
            for (i in 0 until 5) {
                val x = i * (gl.width - 1) / 4
                val y = j * (gl.height - 1) / 4
                val a = gl.getPixel(x, y)
                val b = base.getPixel(min(x, base.width - 1), min(y, base.height - 1))
                dr += abs(((a ushr 16) and 0xFF) - ((b ushr 16) and 0xFF))
                dg += abs(((a ushr 8) and 0xFF) - ((b ushr 8) and 0xFF))
                db += abs((a and 0xFF) - (b and 0xFF))
                n++
            }
        }
        return (dr + dg + db) / (3f * n) > 58f
    }

    private fun drawFull(
        cv: Canvas, st: RecFrameState, c: RecorderConfig,
        tf: Typeface?, infoTf: Typeface?, w: Float, h: Float,
    ) {
        val scale = h / 1080f
        val pad = 28f * scale
        val base = makeBackdrop(st.cover, w.toInt(), h.toInt(), c.bgMode)
        if (base == null) {
            // 26.12.55：没有封面时也给一层原生播放器那样的浅色底
            val gp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, w, h,
                    Color.rgb(250, 246, 244), Color.rgb(232, 228, 232), Shader.TileMode.CLAMP,
                )
            }
            cv.drawRect(0f, 0f, w, h, gp)
        } else if (c.bgMode == "雨季") {
            // 参考实现的 fragment 输出的就是「被雨滴折射后的背景图」本身：
            // 把已经按比例做好的封面底作为 dispImage 上传，GL 输出即该模式背景。
            // 读回空帧时保留封面底，绝不在上面整屏盖一块纯色。
            val gl = RainGlsl.render(base, w.toInt(), h.toInt())
            val useGl = gl != null && !gl.isRecycled && !isBlankGl(gl) && !isBadGl(gl, base) && !isGrayPlate(gl, base)
            val bg: Bitmap = if (useGl) gl!! else base
            cv.drawBitmap(bg, 0f, 0f, null)
        } else {
            cv.drawBitmap(base, 0f, 0f, null)
        }
        // 26.12.55：对应 HigPlayerRoot 的 go.scrim —— 模糊封面上叠一层浅色，
        // 字用深色；截图里的米白/浅粉底与黑灰字就是这么来的。
        val scrim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(168, 249, 246, 244)
        }
        cv.drawRect(0f, 0f, w, h, scrim)
        cv.drawBitmap(infoBitmap(st, c, infoTf, w.toInt(), h.toInt()), 0f, 0f, null)
        if (c.bgMode == "雪天") drawSnowLayer(cv, st, w, h)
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
    private var backMode = ""
    private var backBmp: Bitmap? = null

    /**
     * 26.11.33：背景只有一张专辑封面。
     * 以同一个缩放系数把封面等比放大到铺满输出（center-crop），只裁掉边缘，
     * 不拉伸、不变形、不留纯色边；整帧只做一次轻微盒式模糊。
     * 全程只有一次 drawBitmap：没有第二张图、没有缩略糊层、没有 contain 小图。
     */
    private fun makeBackdrop(cover: Bitmap?, w: Int, h: Int, mode: String): Bitmap? {
        if (cover == null || cover.isRecycled || w <= 0 || h <= 0) return null
        val id = System.identityHashCode(cover)
        if (backCoverId == id && backW == w && backH == h && backMode == mode &&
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
        backMode = mode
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

    private var snow: SnowEffect? = null
    private var snowW = 0
    private var snowH = 0
    private var snowLastMs = -1L

    /** 雪天：把 sn.html 的 canvas 透明层贴到封面底之上，绝不整屏替换背景。 */
    private fun drawSnowLayer(cv: Canvas, st: RecFrameState, w: Float, h: Float) {
        var e = snow
        if (e == null || snowW != w.toInt() || snowH != h.toInt()) {
            e = SnowEffect(w, h)
            snow = e
            snowW = w.toInt()
            snowH = h.toInt()
            snowLastMs = -1L
        }
        val dt = if (snowLastMs < 0) 1f / 60f else (st.positionMs - snowLastMs) / 1000f
        if (snowLastMs < 0 || dt < 0f || dt > 1.5f) {
            // 预览固定显示时长一半、或帧回退：等价于在该时刻重新打开页面
            e.seek(st.positionMs / 1000f)
            e.step(1f / 60f, st.bass, st.mid, st.high)
        } else {
            e.step(dt, st.bass, st.mid, st.high)
        }
        snowLastMs = st.positionMs
        e.renderTo(cv)
    }

    /**
     * 26.12.55：唯一一套信息栏，几何对齐横屏播放器 CoverPane
     * （HigPlayer.kt 477–589）：大圆角封面 + 歌名（粗体深色）+ 歌手（灰）
     * + 星标 / 更多两个圆钮。字体 / 字号 / 字重 / 行距全部独立可调。
     */
    private fun drawNativeInfo(
        cv: Canvas, st: RecFrameState, c: RecorderConfig, infoTf: Typeface?,
        w: Float, h: Float, pad: Float, scale: Float,
    ) {
        val infoW = (w * c.infoRatio.coerceIn(0.18f, 0.60f)).coerceAtMost(w * 0.60f)
        val side = min(infoW * 0.74f, h * 0.60f).coerceAtLeast(40f)
        val cx = pad + (infoW - pad * 2f - side) / 2f
        val cy = (h - side) / 2f - h * 0.10f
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
        val base = c.infoSizeSp.toFloat()
            .coerceIn(REC_INFO_MIN_SP.toFloat(), REC_INFO_MAX_SP.toFloat()) * scale
        val spacing = c.infoSpacing.coerceIn(REC_SPACING_MIN, REC_SPACING_MAX)
        val gap = base * 0.75f * spacing
        val maxTextW = infoW - pad * 2f - base * 2.6f
        val tp = recPaint(c.infoFontMode, c.infoWeight, infoTf).apply {
            textAlign = Paint.Align.LEFT
        }
        var ty = cy + side + base * 1.55f
        // 歌名：22sp SemiBold / go.on 的录制对应
        tp.textSize = base * 1.22f
        tp.color = Color.rgb(22, 20, 24)
        tp.isFakeBoldText = c.infoFontMode == "系统默认" && c.infoWeight >= 500
        cv.drawText(ellipsizeRec(st.song.title, tp, maxTextW), pad, ty, tp)
        // 歌手：17sp / go.muted
        ty += gap + base * 0.42f
        tp.textSize = base * 0.86f
        tp.isFakeBoldText = false
        tp.color = Color.rgb(122, 118, 126)
        cv.drawText(ellipsizeRec(st.song.artist, tp, maxTextW), pad, ty, tp)
        // 星标 / 更多两个圆钮（HigRoundBtn）
        val btnR = base * 0.92f
        val bx = infoW - pad - btnR * 2.6f
        val by = ty - base * 0.75f
        val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, 120, 116, 124)
        }
        cv.drawCircle(bx, by, btnR, bp)
        cv.drawCircle(bx + btnR * 2.5f, by, btnR, bp)
        val ip = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(48, 44, 52)
            style = Paint.Style.FILL
        }
        // 空心五角星
        val star = starOutline(bx, by, btnR * 0.52f)
        val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(48, 44, 52)
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * scale
        }
        cv.drawPath(star, sp)
        for (k in -1..1) {
            cv.drawCircle(bx + btnR * 2.5f, by + k * btnR * 0.42f, btnR * 0.11f, ip)
        }
    }

    /** 圆钮里的空心五角星路径 */
    private fun starOutline(cx: Float, cy: Float, r: Float): Path {
        val p = Path()
        for (i in 0 until 10) {
            val rr = if (i % 2 == 0) r else r * 0.45f
            val a = (-PI.toFloat() / 2f) + i * PI.toFloat() / 5f
            val x = cx + rr * cos(a)
            val y = cy + rr * sin(a)
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
        return p
    }

    /**
     * 26.12.55：唯一一套歌词，形态对齐横屏播放器 WordLyricsList：
     * 左对齐大字列、当前句深色加粗、其余灰色，行距随字号与倍率联动。
     */
    private fun drawNativeLyrics(
        cv: Canvas, st: RecFrameState, c: RecorderConfig, tf: Typeface?,
        lx: Float, lw: Float, centerY: Float, h: Float, scale: Float,
    ) {
        val rows = st.rows
        if (rows.isEmpty()) return
        val pos = recLyricPos(st, c.lyricOffsetMs)
        val base = c.lyricSizeSp.toFloat()
            .coerceIn(REC_LYRIC_MIN_SP.toFloat(), REC_LYRIC_MAX_SP.toFloat()) * scale
        val spacing = c.lyricSpacing.coerceIn(REC_SPACING_MIN, REC_SPACING_MAX)
        val lineH = base * 1.55f * spacing
        val lp = recPaint(c.fontMode, c.fontWeight, tf).apply { textAlign = Paint.Align.LEFT }
        val half = ((h * 0.86f / lineH) / 2f).toInt().coerceIn(2, 12) + 1
        val lo = kotlin.math.floor(pos).toInt() - half
        val hi = kotlin.math.ceil(pos).toInt() + half
        for (i in lo.coerceAtLeast(0)..hi.coerceAtMost(rows.lastIndex)) {
            val d = i - pos
            val focus = recFocus(d)
            val isCur = focus > 0.62f
            lp.textSize = base * (0.80f + 0.24f * focus)
            val w = (c.fontWeight + if (isCur) 100 else 0)
                .coerceIn(REC_WEIGHT_MIN, REC_WEIGHT_MAX)
            if (c.fontMode != "系统默认") {
                runCatching { lp.setFontVariationSettings("'wght' $w") }
            } else {
                lp.isFakeBoldText = w >= 600
            }
            lp.color = if (isCur) Color.rgb(20, 18, 22)
            else Color.argb((96 + 70 * focus).toInt().coerceIn(0, 255), 112, 108, 116)
            val row = rows[i]
            val lines = wrapRecLines(row.text, lp, lw, 3)
            var ly = centerY + d * lineH - (lines.size - 1) * base * 0.55f
            for (l in lines) {
                cv.drawText(l, lx, ly, lp)
                ly += base * 1.06f
            }
            if (c.showTrans && !row.trans.isNullOrBlank()) {
                lp.textSize = base * 0.52f
                lp.isFakeBoldText = false
                lp.color = Color.argb((70 + 90 * focus).toInt().coerceIn(0, 255), 128, 124, 132)
                val tl = wrapRecLines(row.trans!!, lp, lw, 2)
                var ty = ly + base * 0.12f
                for (t in tl) {
                    cv.drawText(t, lx, ty, lp)
                    ty += base * 0.7f
                }
            }
        }
    }
}
