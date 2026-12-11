package de.myocd.gomusic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * 逐字歌词（YRC）与多语言轨解析。
 *
 * 数据源：GET https://mapi.myocd.de5.net/lyric/new?id=<净易云歌曲 id>
 * 响应里同时带：
 *   yrc      原文逐字（[行起ms,行时长ms](字起ms,字时长ms,flag)字…）
 *   ytlrc    逐字版译文（行级 LRC，时间戳与 yrc 行起点一致）
 *   yromalrc 逐字版罗马音（行级 LRC，时间戳与 yrc 行起点一致）
 *   tlyric   通用译文（行级 LRC，时间戳比 yrc 早 20~30ms）
 *   romalrc  通用罗马音（行级 LRC，同样有偏差）
 *   lrc      普通原文歌词（无 yrc 时回退）
 *   klyric   通常为空，忽略
 *
 * 优先级：逐字版 > 通用版；翻译与罗马音按「600ms 容差就近对齐」贴到 yrc 行，
 * 贴不上的再按行序补齐 —— tlyric 的时间戳与 yrc 一行都不相等，不做容差会全丢。
 *
 * 制作信息（作词/作曲/编曲…）是 yrc 开头的 JSON 行，标 meta=true，
 * 静态展示在歌词顶部，不参与播放位置匹配。
 */
data class WordChar(
    val startMs: Long,
    val durMs: Long,
    /** 可能不止一个字符，例如 "Oh " / "last " / "、"，必须整段当一个着色单元 */
    val text: String,
    val flag: Int = 0,
) {
    val endMs: Long get() = startMs + durMs
}

data class WordLine(
    val startMs: Long,
    val durMs: Long,
    val chars: List<WordChar>,
    val text: String,
    /** 中文译文（ytlrc > tlyric） */
    val trans: String? = null,
    /** 罗马音（yromalrc > romalrc） */
    val roman: String? = null,
    /** true = 制作信息行，不高亮不滚动 */
    val meta: Boolean = false,
    /**
     * 26.11.92：单句恰好是 "Music"（M 大写）时判定为前奏 / 间奏 / 尾奏。
     * 0 普通歌词，1 前奏或间奏（隐藏文字，改显示三点动画），2 尾奏
     * （直接从列表移除，见 [WordLyric.outroStartMs]）。
     */
    val breakKind: Int = 0,
)

enum class LyricSource { YRC, LRC, TEXT }

data class WordLyric(
    val lines: List<WordLine>,
    val source: LyricSource,
    val hasWordTiming: Boolean,
    val hasTranslation: Boolean,
    val hasRoman: Boolean,
    /** 26.11.92：尾奏起点。进入尾奏后不再高亮任何一句、不再滚动 */
    val outroStartMs: Long? = null,
) {
    /** 最后一句真正的歌词（不含制作信息 / 间奏标记），尾奏时列表停在它附近 */
    fun lastBodyIndex(): Int = lines.indexOfLast { !it.meta && it.breakKind == 0 }

    /** 当前播放位置落在哪一行；制作信息行跳过，尾奏返回 -1 */
    fun activeIndex(posMs: Long): Int {
        outroStartMs?.let { if (posMs >= it) return -1 }
        var last = -1
        for (i in lines.indices) {
            val l = lines[i]
            if (l.meta) continue
            if (posMs < l.startMs) break
            last = i
            if (posMs < l.startMs + l.durMs.coerceAtLeast(1)) return i
        }
        return last
    }

    /**
     * 退化成行级 LRC 文本。
     *
     * 第 1 期逐字渲染还没接线，播放器里的老 LyricsList 仍吃 LRC 字符串；
     * /lyric/new 的响应里 lrc 字段有时会缺（只有 yrc），这时就用逐字行拼一份，
     * 保证「新接口成功但老界面一片空白」不会发生。
     */
    fun toLrc(): String = lines
        .filter { !it.meta && it.breakKind == 0 && it.text.isNotEmpty() }
        .joinToString("\n") { l ->
            val mm = l.startMs / 60_000L
            val ss = (l.startMs % 60_000L) / 1000L
            val f = l.startMs % 1000L
            "[${mm.toString().padStart(2, '0')}:${ss.toString().padStart(2, '0')}" +
                ".${f.toString().padStart(3, '0')}]${l.text}"
        }
}

enum class CharPhase { PENDING, ACTIVE, SUNG }

data class CharFrame(val char: WordChar, val phase: CharPhase, val progress: Float)

/**
 * 26.12.10：制作信息行（yrc 开头的 JSON 元数据）。
 * 这些是「作词 / 作曲 / 编曲」，不是唱出来的歌词；识别出来标 meta，
 * 静态展示在歌词顶部，绝不参与滚动 / 高亮 / 翻译。
 */
private val CREDIT_PREFIX = listOf(
    "作词", "作曲", "编曲", "制作人", "监制", "出品", "演唱", "词:", "曲:",
    "Lyricist", "Composer", "Arranger", "Producer",
)
private fun isCredit(s: String): Boolean {
    val t = s.trimStart()
    return CREDIT_PREFIX.any { t.startsWith(it, ignoreCase = true) }
}

object WordLyricParser {
    private val json = Json { ignoreUnknownKeys = true }
    private val YRC_LINE = Regex("""^\[(\d+),(\d+)\](.*)$""")
    private val WORD = Regex("""\((-?\d+),(\d+),(\d+)\)""")
    private val LRC_TAG = Regex("""\[(\d{1,3}):(\d{2})(?:\.(\d{1,3}))?\]""")

    /** 对齐容差：tlyric / romalrc 的时间戳普遍比 yrc 早 20~30ms，0ms 严格匹配会全丢 */
    private const val ALIGN_TOLERANCE_MS = 600L

    /** 从 /lyric/new 的完整响应构造；调用方负责 HTTP 与缓存 */
    fun fromNewLyric(o: JsonObject): WordLyric {
try {
        fun field(k: String): String =
            (o[k] as? JsonObject)?.get("lyric")?.jsonPrimitive?.content.orEmpty()
        return parse(
            yrc = field("yrc"),
            ytlrc = field("ytlrc"),
            yromalrc = field("yromalrc"),
            tlyric = field("tlyric"),
            romalrc = field("romalrc"),
            lrc = field("lrc"),
        )
} catch (e: Throwable) { Robustness.log("WordLyric.fromNewLyric", e); throw e }
    }

    fun parse(
        yrc: String = "",
        ytlrc: String = "",
        yromalrc: String = "",
        tlyric: String = "",
        romalrc: String = "",
        lrc: String = "",
    ): WordLyric {
        val hasWordTiming = yrc.isNotBlank()
        val raw = if (hasWordTiming) parseYrc(yrc) else parseLrcAsWord(lrc)
        // 26.11.92：把 "Music" 行转成前奏/间奏/尾奏，尾奏整行移除
        val (marked, outroStart) = markBreaks(raw)
        val trans = prefer(ytlrc, tlyric)
        val roman = prefer(yromalrc, romalrc)
        val lines = attach(marked, trans, roman)
        return WordLyric(
            lines = lines,
            source = when {
                hasWordTiming -> LyricSource.YRC
                lrc.isNotBlank() -> LyricSource.LRC
                else -> LyricSource.TEXT
            },
            hasWordTiming = hasWordTiming,
            hasTranslation = lines.any { !it.trans.isNullOrBlank() },
            hasRoman = lines.any { !it.roman.isNullOrBlank() },
            outroStartMs = outroStart,
        )
    }

    /**
     * 26.11.92：单句只有 "Music" 且 M 大写 = 前奏 / 间奏 / 尾奏标记。
     * 全小写 "music" 是正常的歌词正文（比如歌词里真唱了 music），不处理。
     */
    private fun isMusicMarker(text: String): Boolean = text.trim() == "Music"

    private fun markBreaks(raw: List<WordLine>): Pair<List<WordLine>, Long?> {
        // 后缀计数：第 i 行之后还有多少句真正的歌词
        val after = IntArray(raw.size)
        var n = 0
        for (i in raw.indices.reversed()) {
            after[i] = n
            val l = raw[i]
            if (!l.meta && l.text.isNotBlank() && !isMusicMarker(l.text)) n++
        }
        var outro: Long? = null
        val out = ArrayList<WordLine>(raw.size)
        raw.forEachIndexed { i, l ->
            when {
                l.meta || !isMusicMarker(l.text) -> out += l
                after[i] == 0 -> {
                    // 尾奏：隐藏且不做其它处理，只记起点
                    if (outro == null) outro = l.startMs
                }
                else -> out += l.copy(breakKind = 1)
            }
        }
        return out to outro
    }

    private fun prefer(a: String, b: String): List<Pair<Long, String>> {
        // 26.11.92：译文/罗马音轨里的 "Music" 也去掉，否则按序补齐时
        // 会把间奏标记贴到后一句正文上
        fun clean(x: List<Pair<Long, String>>) = x.filterNot { it.second.trim() == "Music" }
        val x = clean(parseLrc(a))
        return if (x.any { it.second.isNotEmpty() }) x else clean(parseLrc(b))
    }

    /**
     * 行级 LRC → [(ms, text)]。空文本行保留：对齐时要靠它占位，
     * 渲染时再过滤掉。一行带多个时间戳时取最后一个标签后的正文。
     */
    fun parseLrc(text: String): List<Pair<Long, String>> {
try {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<Pair<Long, String>>()
        for (raw in text.lines()) {
            var ms: Long? = null
            var end = 0
            for (m in LRC_TAG.findAll(raw)) {
                val mm = m.groupValues[1].toLong()
                val ss = m.groupValues[2].toLong()
                val fr = m.groupValues[3].padEnd(3, '0').take(3).toLong()
                ms = mm * 60_000L + ss * 1000L + fr
                end = m.range.last + 1
            }
            if (ms != null) out += ms to raw.substring(end).trim()
        }
        return out
} catch (e: Throwable) { Robustness.log("WordLyric.parseLrc", e); throw e }
    }

    /** YRC：元数据 JSON 行 + [起,时长](字起,字时长,flag)字…
     *
     * 26.12.10：有些工具把整段 yrc 写成**一个 JSON 数组**（而不是逐行对象），
     * 或把 `c` 里的元素写成纯字符串；以前这两种都会解析出 0 行，原文随后被
     * 当成「纯文本歌词」显示成满屏 JSON。现在两种都认，且只有真正的制作信息
     * 行才标 meta，普通 JSON 歌词行照样进正文。
     */
    fun parseYrc(text: String): List<WordLine> {
try {
        val out = ArrayList<WordLine>()
        val whole = text.trim()
        if (whole.startsWith("[")) {
            val arr = runCatching {
                json.parseToJsonElement(whole) as? JsonArray
            }.getOrNull()
            if (arr != null) {
                for (e in arr) {
                    val o = e as? JsonObject ?: continue
                    val t = o["t"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
                    val body = lyricsFromC(o["c"])
                    if (body.isNotEmpty()) {
                        out += WordLine(
                            startMs = t, durMs = 0,
                            chars = listOf(WordChar(t, 0, body)),
                            text = body, meta = isCredit(body),
                        )
                    }
                }
                if (out.isNotEmpty()) return out
            }
        }
        for (raw in text.lines()) {
            val s = raw.trim()
            if (s.isEmpty()) continue
            if (s.startsWith("{")) {
                runCatching {
                    val o = json.parseToJsonElement(s).jsonObject
                    val t = o["t"]?.jsonPrimitive?.long ?: 0L
                    val body = lyricsFromC(o["c"])
                    if (body.isNotEmpty()) {
                        out += WordLine(
                            startMs = t, durMs = 0,
                            chars = listOf(WordChar(t, 0, body)),
                            text = body, meta = isCredit(body),
                        )
                    }
                }
                continue
            }
            val m = YRC_LINE.matchEntire(s) ?: continue
            val start = m.groupValues[1].toLong()
            val dur = m.groupValues[2].toLong()
            val rest = m.groupValues[3]
            val hits = WORD.findAll(rest).toList()
            val chars = ArrayList<WordChar>(hits.size)
            if (hits.isEmpty()) {
                if (rest.isNotEmpty()) chars += WordChar(start, dur, rest)
            } else {
                hits.forEachIndexed { i, h ->
                    val stop = if (i + 1 < hits.size) hits[i + 1].range.first else rest.length
                    val body = rest.substring(h.range.last + 1, stop)
                    // 括号后到下一个括号之间的全部文本都属于这个字组，
                    // 不能按「一个字符」切：Can / you / last / Oh 都带尾空格。
                    if (body.isNotEmpty()) {
                        chars += WordChar(
                            h.groupValues[1].toLong(),
                            h.groupValues[2].toLong(),
                            body,
                            h.groupValues[3].toInt(),
                        )
                    }
                }
            }
            if (chars.isEmpty()) continue
            out += WordLine(start, dur, chars, chars.joinToString("") { it.text })
        }
        return out
} catch (e: Throwable) { Robustness.log("WordLyric.parseYrc", e); throw e }
    }

    /** 没有 yrc 时：普通 LRC 退化成「整行一个字组」，仍走同一套渲染，只是整行同时点亮 */
    private fun parseLrcAsWord(lrc: String): List<WordLine> {
try {
        val rows = parseLrc(lrc).filter { it.second.isNotEmpty() }
        return rows.mapIndexed { i, (t, body) ->
            val next = rows.getOrNull(i + 1)?.first ?: (t + 4000L)
            WordLine(t, (next - t).coerceAtLeast(1), listOf(WordChar(t, next - t, body)), body)
        }
} catch (e: Throwable) { Robustness.log("WordLyric.parseLrcAsWord", e); throw e }
    }

    /**
     * 把行级译文/罗马音贴到逐字行：先按时间戳在 600ms 容差内就近取，
     * 再从没用过的行里按序补齐。两条轨各自独立，互不占用。
     */
    private fun attach(
        raw: List<WordLine>,
        trans: List<Pair<Long, String>>,
        roman: List<Pair<Long, String>>,
    ): List<WordLine> {
        val t = alignOne(raw, trans)
        val r = alignOne(raw, roman)
        return raw.mapIndexed { i, l ->
            l.copy(trans = t[i], roman = r[i])
        }
    }

    private fun alignOne(
        raw: List<WordLine>,
        track: List<Pair<Long, String>>,
    ): Map<Int, String> {
        val used = HashSet<Int>()
        val out = HashMap<Int, String>()
        for (i in raw.indices) {
            val l = raw[i]
            if (l.meta || l.breakKind != 0 || l.text.isEmpty()) continue
            var best = ALIGN_TOLERANCE_MS + 1
            var bestJ = -1
            for (j in track.indices) {
                if (j in used || track[j].second.isEmpty()) continue
                val d = kotlin.math.abs(track[j].first - l.startMs)
                if (d < best) { best = d; bestJ = j }
            }
            if (bestJ >= 0 && best <= ALIGN_TOLERANCE_MS) {
                used += bestJ
                out[i] = track[bestJ].second
            }
        }
        val rest = track.filterIndexed { j, _ -> j !in used }.map { it.second }.filter { it.isNotEmpty() }
        var k = 0
        for (i in raw.indices) {
            val l = raw[i]
            if (l.meta || l.text.isEmpty() || out.containsKey(i)) continue
            if (k < rest.size) out[i] = rest[k++]
        }
        return out
    }

    /** c 数组 → 文本：元素可以是 {"tx":"…","li":"…"} 或纯字符串 */
    fun lyricsFromC(c: JsonElement?): String {
try {
        val arr = c as? JsonArray ?: return ""
        return arr.joinToString("") { e ->
            when (e) {
                is JsonObject -> e["tx"]?.jsonPrimitive?.content.orEmpty()
                is JsonPrimitive -> e.content
                else -> ""
            }
        }
} catch (e: Throwable) { Robustness.log("WordLyric.lyricsFromC", e); throw e }
    }

    /**
     * 一行的逐字帧。dur=0 的字（"、" / ", " / "？"）没有自己的时长，
     * 用下一个字的起点或 120ms 兜底，否则那一帧会永远停在 ACTIVE。
     */
    fun frameAt(line: WordLine, posMs: Long): List<CharFrame> {
        return line.chars.mapIndexed { i, c ->
            val nextStart = line.chars.getOrNull(i + 1)?.startMs
            val effEnd = if (c.durMs > 0) c.endMs
            else (nextStart ?: (c.startMs + 120L)).coerceAtLeast(c.startMs + 1)
            when {
                posMs < c.startMs -> CharFrame(c, CharPhase.PENDING, 0f)
                posMs >= effEnd -> CharFrame(c, CharPhase.SUNG, 1f)
                else -> CharFrame(
                    c, CharPhase.ACTIVE,
                    ((posMs - c.startMs).toFloat() / (effEnd - c.startMs)).coerceIn(0f, 1f),
                )
            }
        }
    }
}

/**
 * 26.12.10：歌词文本归一化 —— 修「本地音乐歌词解析错误」。
 *
 * 本地 / 设备音频的容器标签里可能塞进来各种**不是歌词**的结构化文本：
 *  · yrc 逐字原文（首行 `{"t":0,"c":[{"tx":"作词: "}…]}` 制作信息 JSON，
 *    后续 `[起,时长](字起,字时长,flag)字`）；
 *  · `/lyric/new` 完整响应 JSON（yrc / lrc 对象里套 lyric 字符串）；
 *  · `GOMUSIC_META`（DownloadMeta 序列化，含 lrc / yrc 字段）；
 *  · 整段 yrc 被写成一个 JSON 数组。
 *
 * 以前这些文本只要不带 `[mm:ss]` 就被 `lyricLines` 当「纯文本歌词」逐行显示，
 * `ensureTimed` 再补一个时间轴 —— 于是整段 JSON 以大字铺满歌词页（截图那样）。
 *
 * 现在所有来源先过 [normalize]：yrc / JSON 解析成标准 LRC，制作信息行不进
 * 滚动歌词，识别不出的 JSON 一律丢弃；[isStructuredLine] 再给显示层做兜底，
 * 保证任何入口都**不会把 JSON 原样当歌词**。
 */
object LyricNormalize {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val LRC_TAG = Regex("""\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?\]""")
    private val YRC_LINE = Regex("""^\[\d+,\d+\]\(.*\)""")

    /** 是否结构化数据（JSON / yrc 原文），不是人读的歌词 */
    fun isStructured(s: String): Boolean {
        val t = s.trim()
        if (t.isEmpty()) return false
        if (t.startsWith("{")) return t.contains("\"t\"") || t.contains("\"c\"") ||
            t.contains("\"tx\"") || t.contains("\"lyric\"") ||
            t.contains("\"yrc\"") || t.contains("\"lrc\"")
        if (!t.startsWith("[")) return false
        if (LRC_TAG.containsMatchIn(t)) return false   // 普通 LRC 也以 [ 开头
        return t.contains("\"t\"") || t.contains("\"c\"") ||
            t.contains("\"tx\"") || t.contains("\"lyric\"") ||
            t.contains("\"yrc\"") || t.lines().any { YRC_LINE.containsMatchIn(it.trimStart()) }
    }

    /** 单行防御：JSON 行 / yrc 逐字行都要挡掉 */
    fun isStructuredLine(line: String): Boolean {
        val t = line.trim()
        if (t.isEmpty()) return false
        if (YRC_LINE.containsMatchIn(t)) return true
        if (t.startsWith("{") && (t.contains("\"tx\"") || t.contains("\"c\""))) return true
        return isStructured(t)
    }

    /** 归一成标准 LRC；返回空 = 没有可用歌词（应触发在线补词或「暂无歌词」） */
    fun normalize(raw: String): String = normalize(raw, 0)

    /** 整体是不是一个 JSON 值：不能靠「全文有没有 [mm:ss]」判，
     *  因为 /lyric/new 响应里的 lrc 字段本身就带时间戳。 */
    private fun isWholeJson(s: String): Boolean {
        val t = s.trim()
        if (!(t.startsWith("{") || t.startsWith("["))) return false
        val el = runCatching { json.parseToJsonElement(t) }.getOrNull() ?: return false
        return el is JsonObject || el is JsonArray
    }

    private fun normalize(raw: String, depth: Int): String {
try {
        val s = raw.trim()
        if (s.isEmpty() || depth > 4) return ""
        // 1) 整体 JSON（接口响应 / GOMUSIC_META / yrc 数组 / 制作信息行）：
        //    抽不出歌词文本就丢弃，绝不原样显示。
        if (isWholeJson(s)) return fromJson(s, depth) ?: ""
        // 2) yrc 原文：「首行制作信息 JSON + 后面若干 [起,时长](...) 逐字行」
        //    是混合文本、整体不是合法 JSON，交给 parseYrc 逐行解析成 LRC。
        val yrc = runCatching { WordLyricParser.parseYrc(s) }.getOrDefault(emptyList())
        val body = yrc.filter { !it.meta && it.breakKind == 0 && it.text.isNotBlank() }
        if (body.isNotEmpty()) return yrcToLrc(yrc)
        // 3) 只剩制作信息行、没有正文 → 不算歌词（触发在线补词 / 暂无歌词）
        if (yrc.any { it.meta } && cleanPlain(s).isBlank()) return ""
        // 4) 普通 LRC / 纯文本：把混进来的 JSON 行、yrc 逐字行过滤掉
        return cleanPlain(s)
} catch (e: Throwable) { Robustness.log("WordLyric.normalize", e); throw e }
    }

    /** 逐字模型 → LRC（与 WordLyric.toLrc 同口径：丢制作信息 / 间奏 / 尾奏） */
    private fun yrcToLrc(lines: List<WordLine>): String = lines
        .filter { !it.meta && it.breakKind == 0 && it.text.isNotBlank() }
        .joinToString("\n") { l -> "[${fmt(l.startMs)}]${l.text}" }

    private fun fmt(ms: Long): String {
        val m = ms / 60_000L
        val sec = (ms % 60_000L) / 1000L
        val f = ms % 1000L
        return "${m.toString().padStart(2, '0')}:${sec.toString().padStart(2, '0')}" +
            ".${f.toString().padStart(3, '0')}"
    }

    /** 普通文本兜底：一行一行挡掉结构化数据 */
    private fun cleanPlain(s: String): String = s.lines()
        .filterNot { isStructuredLine(it) }
        .joinToString("\n").trim()

    /**
     * 从各类 JSON 里挑出真正能用的歌词文本。
     * 候选按 yrc → lrc → lyric 顺序逐个归一化，取第一个非空的；
     * 只有制作信息（作词/作曲…）的 yrc 行会被丢掉，不冒充歌词。
     */
    private fun fromJson(s: String, depth: Int): String? {
try {
        val el = runCatching { json.parseToJsonElement(s) }.getOrNull() ?: return null
        val candidates = ArrayList<String>()
        when (el) {
            is JsonObject -> {
                for (k in listOf("yrc", "ytlrc", "lrc", "lyric", "lyrics", "GOMUSIC_LRC")) {
                    val v = el[k] ?: continue
                    val txt = when (v) {
                        is JsonObject -> v["lyric"]?.jsonPrimitive?.content
                            ?: v["text"]?.jsonPrimitive?.content
                        is JsonPrimitive -> v.content
                        else -> null
                    }
                    if (!txt.isNullOrBlank()) candidates += txt
                }
                // yrc 单个元数据行 {"t":0,"c":[{"tx":"作词: "},…]}
                val body = WordLyricParser.lyricsFromC(el["c"])
                if (body.isNotBlank() && !isCredit(body)) candidates += body
            }
            is JsonArray -> {
                val sb = StringBuilder()
                for (e in el) {
                    when (e) {
                        is JsonObject -> {
                            val t = e["t"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
                            val body = WordLyricParser.lyricsFromC(e["c"])
                            if (body.isNotBlank() && !isCredit(body))
                                sb.append('[').append(fmt(t)).append(']').append(body).append('\n')
                        }
                        is JsonPrimitive -> if (e.content.isNotBlank() &&
                            !e.content.all { it.isDigit() }) sb.append(e.content).append('\n')
                        else -> Unit
                    }
                }
                if (sb.isNotBlank()) candidates += sb.toString()
            }
            is JsonPrimitive -> if (el.content.isNotBlank()) candidates += el.content
            else -> Unit
        }
        for (c in candidates) {
            val n = normalize(c, depth + 1)
            if (n.isNotBlank()) return n
        }
        return null
} catch (e: Throwable) { Robustness.log("WordLyric.fromJson", e); throw e }
    }
}

/**
 * 26.12.12：/lyric/new 的**原始六轨文本**。
 *
 * 以前下载只存 yrc + lrc，ytlrc / yromalrc / tlyric / romalrc 在写文件的
 * 那一刻就丢了 —— 本地播放时 `WordLyricParser.parse` 只拿到 yrc+lrc，
 * 于是有逐字时间轴却**没有罗马音、没有原版译文**，设备本地文件更连逐字
 * 都拿不到。现在下载、本地 meta、容器标签统一存这六轨，在线/离线都能
 * 还原出与网易云在线播放完全一致的 WordLyric。
 */
data class LyricRaw(
    val yrc: String = "",
    val lrc: String = "",
    val ytlrc: String = "",
    val yromalrc: String = "",
    val tlyric: String = "",
    val romalrc: String = "",
) {
    /** 除 yrc/lrc 之外还有没有多语言轨 */
    val hasTracks: Boolean
        get() = ytlrc.isNotBlank() || yromalrc.isNotBlank() ||
            tlyric.isNotBlank() || romalrc.isNotBlank()

    /** 任一轨有内容就值得构造逐字模型（无 yrc 时退行级，但仍贴罗马音/译文） */
    val hasContent: Boolean
        get() = yrc.isNotBlank() || lrc.isNotBlank() || hasTracks

    fun toWordLyric(): WordLyric = WordLyricParser.parse(
        yrc = yrc,
        ytlrc = ytlrc,
        yromalrc = yromalrc,
        tlyric = tlyric,
        romalrc = romalrc,
        lrc = lrc,
    )
}
