package de.myocd.gomusic

import java.nio.charset.Charset

/**
 * 26.12.41：本地歌词（同名 .lrc / 容器标签 / 下载歌词文件）读取的**统一文本层**。
 *
 * 之前「本地歌词试读失败、乱读」有几类叠着：
 *  - 同名 .lrc 只认 UTF-8 BOM 和「UTF-8 解出 \uFFFD 就退 GBK」，
 *    UTF-16LE/BE BOM、Big5、无 BOM 的 GB18030 会解出满屏 `??` / 控制字符；
 *  - 容器标签窗口里的二进制碎片解出乱码后直接当歌词，逐行补时间轴铺开；
 *  - LRC 元数据行 `[ar:]` / `[offset:]` 与 JSON 结构行混进纯文本歌词，
 *    被当成正文显示，看起来就是「乱读」。
 *
 * 这里只做两件事：按 BOM / 乱码评分挑最像人读文本的编码，再过滤明显不是
 * 歌词的行。时间戳、逐字 YRC、译文轨一律原样保留。
 */
object LocalLyricText {

    private val CTRL = Regex("[\u0000-\u0008\u000B\u000C\u000E-\u001F\uFFFD]")
    /** YRC 逐字行是合法歌词源，归一化层会认它，这里不能当「结构行」删掉 */
    private val YRC_LINE = Regex("""^\[\d+,\d+\]\(.*\)""")
    private val META_TAG = Regex(
        """^\s*\[(?:ar|ti|al|by|offset|length|re|ve|total|au|lr|kana|tool|sign)\s*:[^]]*]\s*$""",
        RegexOption.IGNORE_CASE,
    )

    /** 乱码越少越好；控制字符权重更高（它通常意味着二进制被当文本读了） */
    private fun score(s: String): Int {
        if (s.isEmpty()) return Int.MAX_VALUE
        var bad = 0
        for (c in s) {
            if (c == '\uFFFD') bad += 4
            else if (c in '\u0000'..'\u0008' || c == '\u000B' || c == '\u000C' ||
                c in '\u000E'..'\u001F') bad += 8
        }
        return bad * 1000 / s.length.coerceAtLeast(1)
    }

    /** 挑最可读的一份解码；BOM 优先，其次按乱码评分 */
    fun decode(b: ByteArray): String {
        if (b.isEmpty()) return ""
        val bom = when {
            b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte() ->
                String(b, 3, b.size - 3, Charsets.UTF_8)
            b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() ->
                String(b, 2, b.size - 2, Charsets.UTF_16LE)
            b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() ->
                String(b, 2, b.size - 2, Charsets.UTF_16BE)
            else -> null
        }
        if (bom != null) return bom
        val candidates = ArrayList<String>()
        candidates += String(b, Charsets.UTF_8)
        for (name in listOf("GB18030", "GBK", "Big5", "Windows-1252")) {
            runCatching {
                candidates += String(b, Charset.forName(name))
            }
        }
        return candidates.minBy { score(it) }
    }

    /**
     * 过滤乱码行 / 控制字符 / 元数据标签 / JSON 结构行。
     * 普通 LRC 行、逐字 YRC 行、译文与罗马音轨原样放行。
     */
    fun sanitize(raw: String): String {
        if (raw.isBlank()) return ""
        val out = raw.lines().mapNotNull { line ->
            val noCtrl = CTRL.replace(line, "").trimEnd()
            if (noCtrl.isBlank()) return@mapNotNull null
            // 一行里替换字符 / 控制字符占比过高 = 二进制碎片，不是歌词
            val bad = line.count { it == '\uFFFD' } * 4 +
                line.count { it in '\u0000'..'\u0008' || it == '\u000B' ||
                    it == '\u000C' || it in '\u000E'..'\u001F' } * 8
            if (bad > 0 && bad * 10 >= line.length) return@mapNotNull null
            if (META_TAG.matches(noCtrl)) return@mapNotNull null
            // JSON 行 / 制作信息 JSON 要丢；YRC 逐字行必须留下给归一化层解析
            if (!YRC_LINE.containsMatchIn(noCtrl) &&
                LyricNormalize.isStructuredLine(noCtrl)) return@mapNotNull null
            noCtrl
        }
        return out.joinToString("\n").trim()
    }
}
