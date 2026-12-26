package de.myocd.gomusic

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/** 录制比例（横屏播放器样式是默认 16:9，也支持竖屏 / 方形 / 4:3） */
enum class RecAspect(val label: String, val rw: Float, val rh: Float) {
    R16_9("16:9", 16f, 9f),
    R9_16("9:16", 9f, 16f),
    R1_1("1:1", 1f, 1f),
    R4_3("4:3", 4f, 3f),
}

/**
 * 26.12.55：删除全部录制样式（原「经典 / 圆盘」两套）。
 * 录制画面只有一种 —— 与当前横屏播放器原生样式一致（见 HigPlayerRoot 的
 * land 分支：左 CoverPane + 右 WordLyricsList 大字歌词，模糊封面底）。
 */

/** 短边分辨率档位 */
val REC_RESOLUTIONS = listOf(480, 720, 1080, 1440)

/** 音质：录制时严格按所选档位取文件，不降档、不回退到别的档位 */
val REC_QUALITIES = listOf(
    "standard", "higher", "exhigh", "lossless", "hires",
    "jyeffect", "dolby", "vivid", "jymaster", "sky",
)

/** 录制字体来源：系统默认 / 内置可变思源宋体 / 内置可变思源黑体 / 用户导入 */
val REC_FONT_MODES = listOf("系统默认", "思源宋体", "思源黑体", "导入")

/**
 * 26.12.56：删除背景选择功能。背景固定继承横屏播放器
 * （HigPlayerRoot：模糊高清封面 + go.scrim），不再有高斯模糊 / 雨季 / 雪天三选一。
 */

/** 字号范围：歌词 8–96sp、信息区 10–64sp，两者互不影响 */
/** 26.12.55：行距倍率范围（歌词 / 信息栏各自独立） */
const val REC_SPACING_MIN = 0.70f
const val REC_SPACING_MAX = 2.00f
/** 26.12.56：专辑图片缩放范围 */
const val REC_COVER_SCALE_MIN = 0.40f
const val REC_COVER_SCALE_MAX = 1.60f
/** 走马灯：起步停留 ms、每毫秒滚动像素（按 1080p 归一化） */
const val REC_MARQUEE_HOLD_MS = 1200L
const val REC_MARQUEE_SPEED = 0.055f
/** 字重范围（可变字体 wght 轴，系统字体退化为伪粗体） */
const val REC_WEIGHT_MIN = 100
const val REC_WEIGHT_MAX = 900

const val REC_LYRIC_MIN_SP = 8
const val REC_LYRIC_MAX_SP = 96
const val REC_INFO_MIN_SP = 10
const val REC_INFO_MAX_SP = 64

@Serializable
data class RecorderConfig(
    /** 比例标签，见 [RecAspect] */
    val aspect: String = "16:9",
    /** 短边像素 */
    val resolution: Int = 1080,
    val fps: Int = 30,
    /** 音质档位：录制严格取这一档的文件 */
    val quality: String = "higher",
    /** 歌词字号（sp，按输出高度归一化） */
    val lyricSizeSp: Int = 46,
    /** 左信息区宽度占比，0.18–0.60；默认 0.5 与横屏播放器左右各半一致 */
    val infoRatio: Float = 0.50f,
    /** 歌词行距倍率，见 [REC_SPACING_MIN] / [REC_SPACING_MAX] */
    val lyricSpacing: Float = 1.00f,
    /** 信息栏行距倍率 */
    val infoSpacing: Float = 1.00f,
    /** 歌词全体偏移：正数 = 整体提前（快进），负数 = 延迟，单位毫秒 */
    val lyricOffsetMs: Long = 0L,
    /** 自定义 LRC 全文；空 = 用下载到的原歌词，点「重置」回到空 */
    val customLrc: String = "",
    /** 原声 / 减弱人声 */
    val vocalMode: String = "原声",
    /** 人声减弱强度 0–1，1 约等于伴奏 */
    val vocalStrength: Float = 0.85f,
    /** 歌词字体来源，见 [REC_FONT_MODES] */
    val fontMode: String = "系统默认",
    /** 导入的歌词字体在私有目录的绝对路径，空 = 未导入 */
    val fontPath: String = "",
    /** 歌词字重（可变字体 wght 轴；系统字体按 >=600 退化为伪粗体） */
    val fontWeight: Int = 700,
    /** 信息栏字体来源，与歌词字体互相独立 */
    val infoFontMode: String = "系统默认",
    /** 导入的信息栏字体绝对路径 */
    val infoFontPath: String = "",
    /** 信息栏字重 */
    val infoWeight: Int = 600,
    /** 是否把译文一起录进画面 */
    val showTrans: Boolean = true,
    /** 视频码率 Mbps */
    val bitrateMbps: Int = 8,
    /** 歌曲信息区独立字号（sp，按输出高度归一化），与歌词字号分开控制 */
    val infoSizeSp: Int = 30,
    /** 26.12.55：自定义专辑图片在私有目录的绝对路径，空 = 用歌曲原封面 */
    val customCoverPath: String = "",
    /** 26.12.56：专辑图片大小倍率，见 [REC_COVER_SCALE_MIN] / [REC_COVER_SCALE_MAX] */
    val coverScale: Float = 1.00f,
)

object RecorderPrefs {
    private const val SP = "gomusic_recorder"
    private val json = Http.json

    fun load(ctx: Context): RecorderConfig = runCatching {
        val raw = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).getString("cfg", "") ?: ""
        val c0 = if (raw.isBlank()) RecorderConfig() else json.decodeFromString<RecorderConfig>(raw)
        // 26.12.56：背景选择已删，旧配置里的 bgMode 由 ignoreUnknownKeys 忽略
        val c = c0
        // 兼容旧版：以前只有 fontPath，没有 fontMode；有导入文件时迁移成「导入」
        val migrated = if (c.fontMode == "系统默认" && c.fontPath.isNotBlank())
            c.copy(fontMode = "导入") else c
        // 26.12.55：旧配置（没有 lyricSpacing 键）说明还带着「经典 / 圆盘」
        // 时代的排版参数。样式已删，直接换成横屏播放器原生样式的默认排版，
        // 但比例 / 分辨率 / 音质 / 自定义歌词 / 音频设置等用户选择保留。
        if (raw.isNotBlank() && !raw.contains("\"lyricSpacing\"")) {
            val d = RecorderConfig()
            migrated.copy(
                lyricSizeSp = d.lyricSizeSp, infoRatio = d.infoRatio,
                lyricSpacing = d.lyricSpacing, infoSpacing = d.infoSpacing,
                fontWeight = d.fontWeight, infoWeight = d.infoWeight,
                infoSizeSp = d.infoSizeSp, infoFontMode = d.infoFontMode,
                infoFontPath = "", customCoverPath = "",
            )
        } else migrated
    }.getOrDefault(RecorderConfig())

    fun save(ctx: Context, c: RecorderConfig) {
        runCatching {
            ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
                .putString("cfg", json.encodeToString(c)).apply()
        }
    }

    /** 输出宽高，强制偶数（H.264 编码器要求） */
    fun dims(c: RecorderConfig): Pair<Int, Int> {
        val a = RecAspect.values().firstOrNull { it.label == c.aspect } ?: RecAspect.R16_9
        val short = c.resolution.coerceIn(360, 2160)
        val long = (short * maxOf(a.rw, a.rh) / minOf(a.rw, a.rh)).toInt()
        val w0 = if (a.rw >= a.rh) long else short
        val h0 = if (a.rw >= a.rh) short else long
        return (w0 / 2 * 2) to (h0 / 2 * 2)
    }
}
