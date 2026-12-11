package de.myocd.gomusic

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit

/** 26.12.19：无感插入曲库（索引歌曲）的来源标记与 ssid 前缀 */
const val SRC_INSERT = "insert"
const val INSERT_PREFIX = "ins_"

/**
 * 26.12.18：「插入曲库」。
 *
 * 26.12.36：从一个公开的 **index.html** 拉取 HTML 源代码（里面就是纯文本
 * JSON、无其它内容），即「离线曲库」；解析出一批**自带播放直链**的歌曲，插进曲库参与
 * 搜索、按 albumId / artistId 插进对应网易云专辑 / 歌手详情页，并用 TTML
 * 歌词生成 LRC + 逐字 YRC。索引原文持久化在 Prefs，离线 / 服务重启后
 * 依然能列出歌曲与歌词，不依赖每次联网。
 *
 * 扩展名是 .html，但响应体按「纯文本 JSON」处理：若被 <pre>/<body> 等
 * HTML 外壳包住，只截最外层 {…}/[…] 边界，**绝不剥内部标签** ——
 * lyrics_ttml 里本来就有 <span begin=…> 这类标签，剥了会把逐字歌词毁掉。
 *
 * 解析用 JsonElement 手写而不用 @Serializable：示例里 level / albumId 是
 * 字符串，实际索引可能是数字；playLinks 的值可能是直链、数组或对象；
 * 顶层可能是单对象、数组或 {"songs":[...]}。逐字段放宽才不会被类型差异卡住。
 */
object InsertLib {
    const val DEFAULT_URL =
        "https://cloud.iobit.de5.net/d/d3f17c4d2faae5d4c0f154baca43f075b/index.html"

    /** 已知档位顺序：播放/下载找不到精确档位时按这个顺序降级 */
    private val KNOWN = listOf(
        "standard", "higher", "exhigh", "lossless",
        // 26.12.25：索引里真实出现的「原生 / 高清甄音 / 录音母带」三档，
        // 以前不在 KNOWN 里，只能排在菜单末尾的「未知档位」里。
        "source", "hires", "max", "ultra",
        "jyeffect", "dolby", "vivid", "jymaster", "sky",
    )

    data class Entry(
        val id: String,
        val songName: String,
        val audioQuality: Map<String, String>,
        val playLinks: Map<String, String>,
        val albumId: String,
        val artistId: String,
        val level: Int,
        val ttml: String,
        val artistName: String,
        val albumName: String,
        val cover: String?,
        /** 26.12.23：按歌名在线查到的标准名/专辑/歌手，作为搜索与详情页匹配别名 */
        val searchAlias: String = "",
    ) {
        val ssid: String get() = INSERT_PREFIX + id
        fun toSong(): Song = Song(
            ssid = ssid,
            title = songName,
            artist = artistName,
            album = albumName,
            coverUrl = cover,
            source = SRC_INSERT,
            nmAlbumId = albumId.toLongOrNull() ?: 0L,
            nmArtistId = artistId.toLongOrNull() ?: 0L,
        )
    }

    @Volatile private var loadedRaw = ""
    @Volatile private var loadedNames = ""
    @Volatile private var items: List<Entry> = emptyList()

    fun isInsert(ssid: String?): Boolean = ssid?.startsWith(INSERT_PREFIX) == true

    /** 从 Prefs 读原文并解析；raw / 名字缓存都没变时不重复解析 */
    /**
     * 26.12.36：索引来源固定为单一指定直链 [DEFAULT_URL]（index.html）。
     * 26.12.35 已去掉「原地址 + 线路同路径」并发竞速；线路测速只管 API
     * 基址，和索引来源彻底解耦。
     *
     * 这个 .html 的**源代码里就是纯文本 JSON**，没有其它内容。仍保留独立
     * 短超时客户端（3s 连接 / 6s 读 / 8s 总），拿不到或不是合法 JSON 就返回
     * null，由调用方继续用已落盘的旧索引，静默无感。
     */
    private val INDEX_UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120 Mobile Safari/537.36"

    private val indexClient by lazy {
        Http.client.newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    suspend fun fetchIndex(): String? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(DEFAULT_URL)
                .header("User-Agent", INDEX_UA)
                .build()
            indexClient.newCall(req).execute().use { r ->
                val body = r.body?.string().orEmpty()
                // 26.12.37：把索引这一步写进开发者日志，拿到什么、多少字节、
                // 为什么被拒都能一眼看到，不再靠猜。
                NmLog.note("离线曲库索引 HTTP ${r.code} ${body.length} 字节 ${DEFAULT_URL}")
                if (!r.isSuccessful) return@use null
                val got = extractIndexJson(body)
                NmLog.note(
                    "离线曲库索引提取：" + (if (got == null)
                        "判为非索引内容（HTML 错误页 / 空响应）"
                    else "${got.length} 字符 预览=${got.take(120).replace('\n', ' ')}")
                )
                got
            }
        } catch (e: Exception) {
            // 超时 / DNS / TLS 失败也写进日志，装完一贴就能定位
            NmLog.note("离线曲库索引请求异常：${e.javaClass.simpleName} ${e.message}")
            null
        }
    }

    /**
     * 从 index.html 的响应源码里取出纯文本 JSON。
     *
     * 26.12.37：**这里绝不调用 decodeFromString 做合法性校验**。
     * 26.12.36 加的那道严格校验把「依旧没有插入」变成了必然 —— 用户索引
     * 里存在单引号串（`lyrics_ttml: ''`）、`level` 后漏逗号、尾逗号这类
     * 非严格 JSON，kotlinx 即使开了 isLenient 也**不接受漏逗号**，
     * 于是刚拿到的原文被判非法直接丢弃，永远退回空旧索引。
     * 真正的修复在 [parse] 的 [repairJson]：这里只负责定位边界、反转义、
     * 用「结构信号」排除 HTML 错误页，原文一律原样交给 parse。
     *
     * - 正常情况：整个响应体就是 JSON，原样返回；
     * - 被 `<!doctype>` / `<pre>` 外壳包住：用括号配对精确截到 JSON 结束，
     *   **不剥任何标签**（`lyrics_ttml` 里的 `<span begin=…>` 必须保留），
     *   也不用 lastIndexOf —— HTML 尾部脚本里的 `}` 会多截；
     * - BOM、HTML 实体（`&quot;` / `&#39;` / `&amp;`）先还原。
     */
    private fun extractIndexJson(body: String): String? {
try {
        val t = htmlUnescape(body).trim().removePrefix("\uFEFF")
        if (t.isEmpty()) return null
        // 26.12.37：不能用「第一个平衡结束」——离线曲库若是 NDJSON
        // （多首歌逐行排）会把后面几首全截掉。改成扫出所有顶层值，
        // 只保留到最后一段仍含索引结构键的位置；HTML 尾部脚本段
        // （var x={a:1}）不含这些键，自动被排除，不会污染原文。
        val segs = topLevelSegments(t)
        if (segs.isEmpty()) return null
        val start = segs.first().first
        val end = segs.lastOrNull { (a, b) ->
            looksLikeIndex(t.substring(a, b + 1))
        }?.second ?: return null
        val candidate = t.substring(start, end + 1)
        return candidate.takeIf { looksLikeIndex(it) }
} catch (e: Throwable) { Robustness.log("InsertLib.extractIndexJson", e); throw e }
    }

    /** 扫出所有顶层 JSON 值的 (起, 止) 下标；单引号字符串也认 */
    private fun topLevelSegments(s: String): List<Pair<Int, Int>> {
try {
        val out = ArrayList<Pair<Int, Int>>()
        var depth = 0
        var inStr = false
        var quote = '\u0000'
        var esc = false
        var start = -1
        for (i in s.indices) {
            val c = s[i]
            if (inStr) {
                if (esc) { esc = false; continue }
                if (c == '\\') { esc = true; continue }
                if (c == quote) inStr = false
                continue
            }
            when (c) {
                '"', '\'' -> { inStr = true; quote = c }
                '{', '[' -> {
                    if (depth == 0) start = i
                    depth++
                }
                '}', ']' -> {
                    depth--
                    if (depth == 0 && start >= 0) {
                        out += start to i
                        start = -1
                    }
                }
            }
        }
        return out
} catch (e: Throwable) { Robustness.log("InsertLib.topLevelSegments", e); throw e }
    }

    /** 结构信号，不做 JSON 解析 —— 容错原文必须能过这一关 */
    private fun looksLikeIndex(s: String): Boolean = listOf(
        "songName", "playLinks", "playlinks", "audioQuality",
        "lyrics_ttml", "lyrics", "albumId", "artistId",
        "songs", "tracks", "music",
    ).any { s.contains(it, ignoreCase = true) }

    /**
     * 26.12.41：索引源码里带**说明性注释**时整份解析会失败 —— 用户示例里
     * 值后面直接跟 `(专辑id，发现是该专辑详情页立即插入到第一首)` 这种半角/
     * 全角括号注释，repairJson 会把括号和中文当成 JSON 语法的一部分输出，
     * kotlinx 直接抛异常 → 0 条 → 「插入歌曲无法识别」。
     *
     * 只在**字符串外**剥注释：`//` 行注释、`/* */` 块注释、`(…)` / `（…）`
     * 括号说明。URL（字符串内的 `http://`）、TTML 里的 `<p>(…)</p>`、
     * 歌词正文里的括号一律不碰。
     */
    private fun stripJsonComments(raw: String): String {
try {
        val out = StringBuilder(raw.length)
        var inStr = false
        var quote = '\u0000'
        var esc = false
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (inStr) {
                out.append(c)
                if (esc) { esc = false; i++; continue }
                if (c == '\\') { esc = true; i++; continue }
                if (c == quote) inStr = false
                i++; continue
            }
            when {
                c == '"' || c == '\'' -> { inStr = true; quote = c; out.append(c); i++ }
                c == '/' && i + 1 < raw.length && raw[i + 1] == '/' -> {
                    while (i < raw.length && raw[i] != '\n') i++
                }
                c == '/' && i + 1 < raw.length && raw[i + 1] == '*' -> {
                    i += 2
                    while (i + 1 < raw.length && !(raw[i] == '*' && raw[i + 1] == '/')) i++
                    i = (i + 2).coerceAtMost(raw.length)
                }
                c == '(' || c == '（' -> {
                    val close = if (c == '(') ')' else '）'
                    i++
                    var depth = 1
                    while (i < raw.length && depth > 0) {
                        if (raw[i] == c) depth++
                        else if (raw[i] == close) depth--
                        i++
                    }
                    // 注释前的逗号保留；若注释后面紧跟新字段，repairJson 会补逗号
                }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString()
} catch (e: Throwable) { Robustness.log("InsertLib.stripJsonComments", e); throw e }
    }

    /** HTML 源码里查看/复制常见的实体还原；&amp; 必须放最后避免二次解 */
    private fun htmlUnescape(s: String): String = s
        .replace("&quot;", "\"")
        .replace("&#34;", "\"")
        .replace("&apos;", "'")
        .replace("&#39;", "'")
        .replace("&#x27;", "'", ignoreCase = true)
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")

    fun ensure(ctx: Context) {
try {
        val p = Prefs(ctx)
        val raw = p.insertLibRaw
        val names = p.insertLibNames
        if (raw == loadedRaw && names == loadedNames) return
        load(raw, names)
} catch (e: Throwable) { Robustness.log("InsertLib.ensure", e); throw e }
    }

    fun load(raw: String, namesJson: String = ""): List<Entry> {
try {
        loadedRaw = raw
        loadedNames = namesJson
        // 26.12.20：索引刷新后直链可能换成别的音质，探测缓存全部作废
        clearProbeCache()
        val names = runCatching {
            Http.json.decodeFromString<Map<String, String>>(namesJson.ifBlank { "{}" })
        }.getOrDefault(emptyMap())
        // 26.12.32：解析**异常**时保留上一次已插好的条目，不要把曲库清空。
        // parse 正常返回空列表仍然生效（索引确实没有歌曲时允许清空）。
        val parsed = runCatching { parse(raw, names) }.getOrNull()
        items = parsed ?: items
        // 26.12.23：重启后同样要把上次在线补全的专辑/歌手 id 与名称还原
        items = items.map { e -> applyMeta(e, metaOf(names, e.id)) }
        return items
} catch (e: Throwable) { Robustness.log("InsertLib.load", e); throw e }
    }

    fun entries(): List<Entry> = items
    fun count(): Int = items.size
    fun all(): List<Song> = items.map { it.toSong() }
    private fun entry(ssid: String): Entry? = items.firstOrNull { it.ssid == ssid }

    /** 名字缓存：按 id 补出来的专辑名 / 歌手名 / 封面，避免重启后重复查接口 */
    fun namesFromJson(): Map<String, String> = runCatching {
        Http.json.decodeFromString<Map<String, String>>(loadedNames.ifBlank { "{}" })
    }.getOrDefault(emptyMap())

    /**
     * 26.12.25：[done] 是「已按 id 查过」的标记集合，写进缓存后下次启动
     * 不再重复请求；成功补出来的名字 / 封面无论是空还是有值都走这里。
     */
    fun applyNames(
        extra: Map<String, String>,
        done: Set<String> = emptySet(),
    ): Map<String, String> {
        // done 里已是完整的 "m_a_<id>" / "m_r_<id>" 键，与 hasIdMeta 对齐
        val marks = done.associateWith { "1" }
        val merged = namesFromJson() + extra + marks
        loadedNames = Http.json.encodeToString(merged)
        items = items.map { e ->
            e.copy(
                albumName = e.albumName.ifBlank { merged["a${e.albumId}"].orEmpty() },
                artistName = e.artistName.ifBlank { merged["r${e.artistId}"].orEmpty() },
                cover = e.cover?.takeIf { it.isNotBlank() } ?: merged["c${e.albumId}"]?.takeIf { it.isNotBlank() },
            )
        }
        return merged
    }

    /** 该 id 是否已经在某次刷新里查过（成功或失败都算，避免每次启动重查） */
    fun hasIdMeta(kind: String, id: String): Boolean =
        namesFromJson()["m_${kind}_$id"] != null

    // ------------------------------------------------------------ 26.12.23 在线补全

    /** 每首歌的补全结果以 JSON 字符串存在 insertLibNames 的 "s<id>" 键里 */
    private fun metaOf(names: Map<String, String>, id: String): Map<String, String> =
        runCatching {
            Http.json.decodeFromString<Map<String, String>>(names["s$id"].orEmpty())
        }.getOrDefault(emptyMap())

    private fun applyMeta(e: Entry, m: Map<String, String>): Entry {
try {
        if (m.isEmpty()) return e
        val aid = m["albumId"].orEmpty().toLongOrNull()?.takeIf { it > 0 }?.toString().orEmpty()
        val rid = m["artistId"].orEmpty().toLongOrNull()?.takeIf { it > 0 }?.toString().orEmpty()
        val hasA = e.albumId.toLongOrNull()?.let { it > 0 } == true
        val hasR = e.artistId.toLongOrNull()?.let { it > 0 } == true
        return e.copy(
            songName = e.songName.ifBlank { m["name"].orEmpty() },
            // json 里的 "000" / 空 id 一律用在线查到的真实 id 覆盖
            albumId = if (hasA) e.albumId else aid.ifEmpty { e.albumId },
            artistId = if (hasR) e.artistId else rid.ifEmpty { e.artistId },
            albumName = e.albumName.ifBlank { m["album"].orEmpty() },
            artistName = e.artistName.ifBlank { m["artist"].orEmpty() },
            cover = e.cover?.takeIf { it.isNotBlank() } ?: m["cover"]?.takeIf { it.isNotBlank() },
            searchAlias = m["name"].orEmpty(),
        )
} catch (e: Throwable) { Robustness.log("InsertLib.applyMeta", e); throw e }
    }

    /**
     * 把按歌名查到的在线信息写进名字缓存并返回合并结果。
     * 同时补 a<albumId> / r<artistId> / c<albumId>，重启后 load() 也能还原。
     */
    fun applyOnlineMeta(extra: Map<String, Map<String, String>>): Map<String, String> {
try {
        if (extra.isEmpty()) return namesFromJson()
        val merged = namesFromJson().toMutableMap()
        for ((id, m) in extra) {
            merged["s$id"] = Http.json.encodeToString(m)
            val aid = m["albumId"].orEmpty()
            val rid = m["artistId"].orEmpty()
            if (aid.toLongOrNull()?.let { it > 0 } == true) {
                m["album"]?.takeIf { it.isNotBlank() }?.let { merged["a$aid"] = it }
                m["cover"]?.takeIf { it.isNotBlank() }?.let { merged["c$aid"] = it }
            }
            if (rid.toLongOrNull()?.let { it > 0 } == true) {
                m["artist"]?.takeIf { it.isNotBlank() }?.let { merged["r$rid"] = it }
            }
        }
        loadedNames = Http.json.encodeToString(merged)
        items = items.map { e -> applyMeta(e, extra[e.id].orEmpty()) }
        return merged.toMap()
} catch (e: Throwable) { Robustness.log("InsertLib.applyOnlineMeta", e); throw e }
    }

    /** 是否已有这首歌的在线补全结果 */
    fun hasOnlineMeta(id: String): Boolean =
        namesFromJson()["s$id"]?.isNotBlank() == true

    /**
     * 26.12.41：搜索匹配除标题 / 歌手 / 专辑 / 在线别名外，也认**歌词文本**。
     * 歌词是内嵌文本或已经拉过的链接内容时直接参与匹配，不在这里发网络请求
     * （搜索每敲一个字都会调，绝不能阻塞）。
     */
    fun matchesAlias(ssid: String, k: String): Boolean {
try {
        if (k.isBlank()) return false
        val e = entry(ssid) ?: return false
        if (e.searchAlias.contains(k, true)) return true
        return lyricForSearch(ssid).contains(k, true)
} catch (e: Throwable) { Robustness.log("InsertLib.matchesAlias", e); throw e }
    }

    /** 歌词链接内容只在成功时缓存，播放切歌 / 搜索都能复用，不重复下载 */
    private val lyricUrlCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** 供搜索用的歌词纯文本：绝不做网络请求 */
    private fun lyricForSearch(ssid: String): String {
try {
        val raw = entry(ssid)?.ttml.orEmpty()
        if (raw.isBlank()) return ""
        val body = if (raw.startsWith("http")) lyricUrlCache[raw].orEmpty() else raw
        if (body.isBlank()) return ""
        return runCatching { LyricNormalize.normalize(body) }
            .getOrDefault(body).lines().joinToString(" ") { it.trim() }
} catch (e: Throwable) { Robustness.log("InsertLib.lyricForSearch", e); throw e }
    }

    /** 后台预取歌词链接（静默、限并发，失败不提示），让「歌词命中搜索」尽快可用 */
    fun prefetchLyricUrls(entries: List<Entry> = items) {
try {
        val urls = entries.map { it.ttml }
            .filter { it.startsWith("http") && !lyricUrlCache.containsKey(it) }
            .distinct().take(24)
        if (urls.isEmpty()) return
        val scope = kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.SupervisorJob()
        )
        val sem = kotlinx.coroutines.sync.Semaphore(6)
        urls.forEach { u -> scope.launch {
            sem.acquire()
            try { runCatching { fetchLyricUrl(u) }.getOrNull() }
            finally { sem.release() }
        } }
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("InsertLib.prefetchLyricUrls", e) }
    }

    /** 按 level 升序（0 最前）给搜索结果排序 */
    fun allByLevel(): List<Song> = items.sortedBy { it.level }.map { it.toSong() }

    // ------------------------------------------------------------ JSON 解析

    /**
     * 26.12.25：索引可能不是严格 JSON —— 单引号字符串、值之间漏逗号、
     * 尾逗号、BOM。isLenient 只能容忍一部分，这里先做一遍无损修复：
     * 单引号改双引号、漏逗号补逗号、丢尾逗号。合法 JSON 原样不变。
     */
    private fun repairJson(raw: String): String {
try {
        // 26.12.41：先剥掉字符串外的说明注释，再修单引号 / 漏逗号 / 尾逗号
        val s = stripJsonComments(raw).trim().removePrefix("\uFEFF")
        val out = StringBuilder(s.length + 32)
        var inStr = false
        var quote = '"'
        var esc = false
        var last = ' '      // 上一个输出的非空白字符（字符串外）
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (inStr) {
                if (esc) {
                    // 单引号串里的 \' 是「字面单引号」，转成双引号串后不需要转义；
                    // 其余转义（\n / \\ / \" …）必须连反斜杠一起保留，
                    // 否则生成的是非法 JSON。
                    if (c == '\'' && quote == '\'') out.append('\'')
                    else { out.append('\\'); out.append(c) }
                    esc = false; i++; continue
                }
                if (c == '\\') { out.append(c); esc = true; i++; continue }
                if (c == quote) {
                    out.append('"'); inStr = false; last = '"'; i++; continue
                }
                if (c == '"') out.append("\\\"") else out.append(c)
                i++; continue
            }
            when {
                c == '"' || c == '\'' -> {
                    // 前一个非空白字符是字符串结尾 / 对象结尾 / 数字，说明漏了逗号
                    if (last in listOf('"', '}', ']') || last.isDigit() ||
                        last.isLetter()) out.append(',')
                    inStr = true; quote = c; out.append('"'); i++
                }
                c == ',' -> {
                    var j = i + 1
                    while (j < s.length && s[j].isWhitespace()) j++
                    if (j < s.length && (s[j] == '}' || s[j] == ']')) { i++; continue }
                    out.append(c); last = c; i++
                }
                c.isWhitespace() -> i++
                else -> { out.append(c); last = c; i++ }
            }
        }
        return out.toString()
} catch (e: Throwable) { Robustness.log("InsertLib.repairJson", e); throw e }
    }

    /** 整体解析优先；失败再按顶层 JSON 值切段（NDJSON / 多对象连排） */
    private fun parseRoots(raw: String): List<JsonElement> {
try {
        // 26.12.41：剥注释后的原文也要参与整体解析与分段，避免「带注释的
        // 索引整体解析失败、分段又用未剥注释的原文」导致两种都失败。
        val cleaned = stripJsonComments(raw)
        runCatching { Http.json.decodeFromString<JsonElement>(repairJson(raw)) }
            .getOrNull()?.let { return listOf(it) }
        runCatching { Http.json.decodeFromString<JsonElement>(cleaned) }
            .getOrNull()?.let { return listOf(it) }
        runCatching { Http.json.decodeFromString<JsonElement>(raw) }
            .getOrNull()?.let { return listOf(it) }
        val out = ArrayList<JsonElement>()
        for (chunk in splitTopLevelJson(cleaned)) {
            val e = runCatching { Http.json.decodeFromString<JsonElement>(repairJson(chunk)) }
                .getOrNull()
                ?: runCatching { Http.json.decodeFromString<JsonElement>(chunk) }.getOrNull()
            if (e != null) out += e
        }
        if (out.isEmpty())
            for (chunk in splitTopLevelJson(raw)) {
                val e = runCatching { Http.json.decodeFromString<JsonElement>(repairJson(chunk)) }
                    .getOrNull()
                    ?: runCatching { Http.json.decodeFromString<JsonElement>(chunk) }.getOrNull()
                if (e != null) out += e
            }
        return out
} catch (e: Throwable) { Robustness.log("InsertLib.parseRoots", e); throw e }
    }

    /** 按顶层括号/引号深度把源码切成多个 JSON 值；单引号也认 */
    private fun splitTopLevelJson(s: String): List<String> {
try {
        val out = ArrayList<String>()
        var depth = 0
        var inStr = false
        var quote = '\u0000'
        var esc = false
        var start = -1
        for (i in s.indices) {
            val c = s[i]
            if (inStr) {
                if (esc) { esc = false; continue }
                if (c == '\\') { esc = true; continue }
                if (c == quote) inStr = false
                continue
            }
            when (c) {
                '"', '\'' -> { inStr = true; quote = c }
                '{', '[' -> {
                    if (depth == 0) start = i
                    depth++
                }
                '}', ']' -> {
                    depth--
                    if (depth == 0 && start >= 0) {
                        out += s.substring(start, i + 1)
                        start = -1
                    }
                }
            }
        }
        if (start >= 0) out += s.substring(start)   // 截断尾部也交给 repairJson 试一次
        return out.map { it.trim() }.filter { it.isNotBlank() }
} catch (e: Throwable) { Robustness.log("InsertLib.splitTopLevelJson", e); throw e }
    }

    private fun parse(raw: String, names: Map<String, String>): List<Entry> {
try {
        if (raw.isBlank()) return emptyList()
        // 26.12.37：「离线曲库」的 html 源码可能不是单个 JSON 值 ——
        // 多首歌逐行排（NDJSON）或多个对象直接连排，整体解析会整份失败。
        // 先整体、再按顶层括号切段逐段解析，兼容这三种形态。
        val roots = parseRoots(raw)
        val arr: List<JsonElement> = roots.flatMap { root -> when {
            root is JsonArray -> root.toList()
            root is JsonObject -> {
                val nested = listOf("songs", "list", "data", "items", "tracks", "music")
                    .asSequence()
                    .mapNotNull { root[it] }
                    .firstOrNull()
                when {
                    nested is JsonArray -> nested.toList()
                    nested is JsonObject -> listOf(nested)
                    else -> {
                        // 26.12.25：按 id 索引的 map（{"lyfs":{...},"d02":{...}}）。
                        // 旧版要求 **所有** value 都是 JsonObject，索引里只要混进
                        // 一个 version / updated 之类的标量就整份判空 —— 这正是
                        // 「依旧不会插入」的常见形态。现在只挑「像歌曲」的对象。
                        val candidates = root.values.filterIsInstance<JsonObject>()
                            .filter { o ->
                                (o["songName"] != null || o["name"] != null ||
                                    o["title"] != null || o["song"] != null) &&
                                    (o["playLinks"] != null || o["playlinks"] != null ||
                                        o["links"] != null || o["urls"] != null)
                            }
                        if (candidates.isNotEmpty()) candidates else listOf(root)
                    }
                }
            }
            else -> emptyList()
        } }
        return arr.mapIndexedNotNull { i, el ->
            val o = el as? JsonObject ?: return@mapIndexedNotNull null
            val name = str(o, "songName", "name", "title", "song")
            if (name.isBlank()) return@mapIndexedNotNull null
            val id = str(o, "id", "songId", "sid").ifBlank { "i$i" }
            val albumId = str(o, "albumId", "album_id", "alId")
            val artistId = str(o, "artistId", "artist_id", "arId")
            val lvl = str(o, "level", "priority", "order", "sort").trim().toIntOrNull() ?: 0
            Entry(
                id = id,
                songName = name,
                audioQuality = strMap(o, "audioQuality", "qualities", "quality"),
                playLinks = strMap(o, "playLinks", "playlinks", "links", "urls"),
                albumId = albumId,
                artistId = artistId,
                level = lvl,
                // 26.12.41：新索引用 `lyrics`，可能是内嵌 TTML/LRC，
                // 也可能是一个指向歌词 JSON / LRC 的链接
                ttml = str(o, "lyrics_ttml", "lyricsTtml", "ttml", "lyric_ttml",
                    "lyrics", "lyric", "lyricUrl", "lyricsUrl", "lyric_json", "lyricJson"),
                artistName = str(o, "artistName", "artist", "singer", "arName")
                    .ifBlank { names["r$artistId"].orEmpty() },
                albumName = str(o, "albumName", "album", "alName")
                    .ifBlank { names["a$albumId"].orEmpty() },
                cover = str(o, "cover", "coverUrl", "picUrl", "albumPicUrl", "image")
                    .takeIf { it.isNotBlank() } ?: names["c$albumId"]?.takeIf { it.isNotBlank() },
            )
        }.filter { it.playLinks.isNotEmpty() }
} catch (e: Throwable) { Robustness.log("InsertLib.parse", e); throw e }
    }

    private fun field(o: JsonObject, vararg names: String): JsonElement? =
        names.firstNotNullOfOrNull { o[it] }

    private fun textOf(e: JsonElement?): String = when (e) {
        is JsonPrimitive -> e.content
        is JsonArray -> e.firstOrNull()?.let { textOf(it) }.orEmpty()
        is JsonObject -> str(e, "url", "link", "value", "text", "name")
        else -> ""
    }

    private fun str(o: JsonObject, vararg names: String): String = textOf(field(o, *names)).trim()

    private fun strMap(o: JsonObject, vararg names: String): Map<String, String> {
try {
        val m = field(o, *names) as? JsonObject ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        m.forEach { (k, v) ->
            val t = textOf(v)
            if (t.isNotBlank()) out[k] = t
        }
        return out
} catch (e: Throwable) { Robustness.log("InsertLib.strMap", e); throw e }
    }

    // ------------------------------------------------------------ 音质 / 播放

    /**
     * 26.12.42：这首歌**实际提供**的档位，完全来自索引 `playLinks` 的键。
     * 不补固定档位、不按 NM_LEVELS 过滤（索引给的 source/max/ultra 也照列），
     * 只按已知顺序排一下；索引里没有的档位一个都不显示。
     */
    fun levels(ssid: String): List<String> {
try {
        val keys = entry(ssid)?.playLinks?.keys ?: return emptyList()
        return KNOWN.filter { it in keys } + keys.filter { it !in KNOWN }.sorted()
} catch (e: Throwable) { Robustness.log("InsertLib.levels", e); throw e }
    }

    /**
     * 26.12.42：档位名直接用索引 `audioQuality` 里的中文名（标准 / 无损 /
     * Hi-Res…）。不再用写死的 nmLevelLabel，也不再显示 Range 探测出的码率规格
     * —— 索引写什么就显示什么，没写标签就显示档位 key 本身。
     */
    fun levelLabel(ssid: String, lv: String): String {
try {
        val e = entry(ssid) ?: return lv
        return e.audioQuality[lv]?.takeIf { it.isNotBlank() }?.trim() ?: lv
} catch (e: Throwable) { Robustness.log("InsertLib.levelLabel", e); throw e }
    }

    /** 多首插入歌混合下载时，取第一首给了中文名的标签 */
    fun levelLabelOf(ssids: List<String>, lv: String): String =
        ssids.asSequence().map { levelLabel(it, lv) }
            .firstOrNull { it != lv } ?: lv

    // ------------------------------------------------------------ 实际音质探测

    /**
     * 一次探测的实际音频规格。码率优先用容器里的真实字节率 / 总时长推算，
     * 不是索引里那个「标准 / 无损 / Hi-Res」的标签。
     */
    data class Quality(
        val format: String,
        val sampleRateHz: Int,
        val bits: Int,
        val channels: Int,
        val floating: Boolean,
        val bitrateBps: Long,
        val sizeBytes: Long,
    ) {
        /** compact=true 给播放器音质菜单（窄），false 给下载弹窗（宽） */
        fun label(compact: Boolean): String {
try {
            val parts = ArrayList<String>()
            if (bitrateBps > 0) {
                parts += if (compact) String.format(Locale.US, "%.1fM", bitrateBps / 1_000_000.0)
                else String.format(Locale.US, "%.1f Mbps", bitrateBps / 1_000_000.0)
            }
            if (sampleRateHz > 0) {
                parts += if (compact) "${sampleRateHz / 1000}k"
                else "$sampleRateHz Hz"
            }
            parts += if (floating) {
                if (compact) "${bits}f" else "$bits-bit float PCM"
            } else if (bits > 0) {
                if (compact) "${bits}b" else "$bits-bit PCM"
            } else format
            if (compact && parts.size >= 3) {
                // 菜单太窄：只留「码率 · 采样率/位深」，格式名省略
                return parts[0] + " · " + parts[1] + "/" + parts[2]
            }
            return parts.joinToString(" · ")
} catch (e: Throwable) { Robustness.log("InsertLib.label", e); throw e }
        }
    }

    private const val MAX_PROBE_BYTES = 128 * 1024
    private const val PROBE_TTL_MS = 60_000L
    private const val PROBE_UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120 Mobile Safari/537.36"
    private val probeCache =
        java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Quality?>>()

    fun clearProbeCache() { probeCache.clear() }

    /** 探测这首歌某个档位直链的真实规格；必须在 IO 线程调用 */
    fun probeQuality(ssid: String, level: String): Quality? {
try {
        val url = playUrlWithLevel(ssid, level)?.first ?: return null
        return probeUrl(url)
} catch (e: Throwable) { Robustness.log("InsertLib.probeQuality", e); throw e }
    }

    /** Range 读文件头部（不支持 Range 的服务端返回 200 也照样读前 128KB） */
    fun probeUrl(url: String): Quality? {
try {
        val now = System.currentTimeMillis()
        val hit = probeCache[url]
        if (hit != null && now - hit.first < PROBE_TTL_MS) return hit.second
        val q = try {
            val req = Request.Builder().url(url)
                .header("Range", "bytes=0-$MAX_PROBE_BYTES")
                .header("User-Agent", PROBE_UA)
                .build()
            Http.client.newCall(req).execute().use { r ->
                if (!r.isSuccessful && r.code != 206) {
                    null
                } else {
                    val total = r.header("Content-Range")
                        ?.substringAfterLast('/', "")?.toLongOrNull()
                        ?: r.body?.contentLength()?.takeIf { it > 0 }
                        ?: -1L
                    val buf = ByteArray(MAX_PROBE_BYTES)
                    var read = 0
                    r.body?.byteStream()?.use { input ->
                        while (read < MAX_PROBE_BYTES) {
                            val n = input.read(buf, read, MAX_PROBE_BYTES - read)
                            if (n < 0) break
                            read += n
                        }
                    }
                    parseQuality(if (read == buf.size) buf else buf.copyOf(read),
                        total, r.header("Content-Type"))
                }
            }
        } catch (e: Exception) {
            null
        }
        probeCache[url] = now to q
        return q
} catch (e: Throwable) { Robustness.log("InsertLib.probeUrl", e); throw e }
    }

    private fun u16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 255) or ((b[o + 1].toInt() and 255) shl 8)

    private fun u32(b: ByteArray, o: Int): Long =
        (u16(b, o).toLong()) or (u16(b, o + 2).toLong() shl 16)

    private fun ascii(b: ByteArray, o: Int, n: Int): String =
        buildString { for (i in 0 until n) append((b[o + i].toInt() and 255).toChar()) }

    private fun find(b: ByteArray, needle: String, from: Int = 0): Int {
try {
        val n = needle.toByteArray(Charsets.US_ASCII)
        outer@ for (i in from..(b.size - n.size)) {
            for (j in n.indices) if (b[i + j] != n[j]) continue@outer
            return i
        }
        return -1
} catch (e: Throwable) { Robustness.log("InsertLib.find", e); throw e }
    }

    /** 只解析容器头，不下载整首；解析不出精确规格时至少给格式与大小 */
    private fun parseQuality(b: ByteArray, total: Long, ct: String?): Quality? {
try {
        if (b.isEmpty()) return Quality(
            ct?.substringAfter('/')?.uppercase(Locale.US) ?: "音频",
            0, 0, 0, false, 0, total,
        )
        // ---------- WAV / RIFF（含 IEEE float 与 WAVEFORMATEXTENSIBLE） ----------
        if (b.size >= 12 && ascii(b, 0, 4) == "RIFF" && ascii(b, 8, 4) == "WAVE") {
            var o = 12
            while (o + 8 <= b.size) {
                val id = ascii(b, o, 4)
                val sz = u32(b, o + 4).toInt().coerceAtLeast(0)
                if (id == "fmt " && o + 8 + 16 <= b.size) {
                    val tag = u16(b, o + 8)
                    val ch = u16(b, o + 10)
                    val sr = u32(b, o + 12).toInt()
                    val byteRate = u32(b, o + 16)
                    val bits = u16(b, o + 22)
                    val floating = tag == 3 || (
                        tag == 0xFFFE && o + 8 + 40 <= b.size &&
                            u32(b, o + 8 + 24) == 3L // IEEE_FLOAT SubFormat GUID Data1
                        )
                    return Quality(
                        if (floating) "WAV float" else "WAV PCM",
                        sr, bits, ch, floating, byteRate * 8, total,
                    )
                }
                if (id == "data" || sz <= 0) break
                o += 8 + sz
                if (o % 2 != 0) o++ // chunk 对齐
            }
            return Quality("WAV", 0, 0, 0, false, 0, total)
        }
        // ---------- FLAC STREAMINFO ----------
        if (b.size >= 42 && ascii(b, 0, 4) == "fLaC") {
            val type = b[4].toInt() and 0x7F
            val len = ((b[5].toInt() and 255) shl 16) or
                ((b[6].toInt() and 255) shl 8) or (b[7].toInt() and 255)
            if (type == 0 && len >= 34 && b.size >= 42) {
                // STREAMINFO 数据从文件偏移 8 开始：前 10 字节是块大小/帧大小，
                // 采样率/声道/位深/总样本数在数据偏移 10 → 文件偏移 18。
                val sr = ((b[18].toInt() and 255) shl 12) or
                    ((b[19].toInt() and 255) shl 4) or
                    ((b[20].toInt() and 255) shr 4)
                val ch = (((b[20].toInt() and 255) shr 1) and 7) + 1
                val bits = ((((b[20].toInt() and 255) and 1) shl 4) or
                    ((b[21].toInt() and 255) shr 4)) + 1
                val samples = (((b[21].toInt() and 255) and 0x0F).toLong() shl 32) or
                    (u32(b, 22) and 0xFFFFFFFFL)
                val dur = if (sr > 0 && samples > 0) samples.toDouble() / sr else 0.0
                val br = if (dur > 0 && total > 0) ((total * 8).toDouble() / dur).toLong() else 0L
                return Quality("FLAC", sr, bits, ch, false, br, total)
            }
            return Quality("FLAC", 0, 0, 0, false, 0, total)
        }
        // ---------- MP3（跳过 ID3v2 后找帧头） ----------
        var mp3From = 0
        if (b.size >= 10 && ascii(b, 0, 3) == "ID3") {
            val sync = ((b[6].toInt() and 0x7F) shl 21) or
                ((b[7].toInt() and 0x7F) shl 14) or
                ((b[8].toInt() and 0x7F) shl 7) or (b[9].toInt() and 0x7F)
            mp3From = 10 + sync
        }
        for (i in mp3From until b.size - 4) {
                if ((b[i].toInt() and 255) != 0xFF ||
                    (b[i + 1].toInt() and 0xE0) != 0xE0) continue
                val h = (b[i + 1].toInt() and 255)
                val verBits = (h shr 3) and 3   // 3=MPEG1, 2=MPEG2, 0=MPEG2.5
                val layer = (h shr 1) and 3
                val brIdx = (b[i + 2].toInt() shr 4) and 0xF
                val srIdx = (b[i + 2].toInt() shr 2) and 3
                val mode = (b[i + 3].toInt() shr 6) and 3
                if (layer != 1 || brIdx in 0..0 || brIdx == 15 || srIdx == 3) continue
                val srTable = when (verBits) {
                    3 -> intArrayOf(44100, 48000, 32000)
                    2 -> intArrayOf(22050, 24000, 16000)
                    else -> intArrayOf(11025, 12000, 8000)
                }
                val brTable = if (verBits == 3)
                    intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
                else
                    intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
                return Quality(
                    "MP3", srTable[srIdx], 16, if (mode == 3) 1 else 2,
                    false, brTable[brIdx] * 1000L, total,
                )
            }
        // ---------- Ogg（Opus / Vorbis identification header） ----------
        if (b.size >= 28 && ascii(b, 0, 4) == "OggS") {
            val segs = b[26].toInt() and 255
            val start = 27 + segs
            if (start + 8 < b.size) {
                if (ascii(b, start, 8) == "OpusHead" && start + 16 <= b.size) {
                    return Quality(
                        "Opus", u32(b, start + 12).toInt(),
                        16, b[start + 9].toInt() and 255, false, 0, total,
                    )
                }
                if (b[start].toInt() == 1 && start + 7 < b.size &&
                    ascii(b, start + 1, 6) == "vorbis" && start + 24 <= b.size) {
                    return Quality(
                        "Vorbis", u32(b, start + 12).toInt(),
                        16, b[start + 11].toInt() and 255, false,
                        u32(b, start + 20), total,
                    )
                }
            }
            return Quality("Ogg", 0, 0, 0, false, 0, total)
        }
        // ---------- MP4 / M4A：读 mvhd 时长估算平均码率 ----------
        if (b.size >= 12 && ascii(b, 4, 4) == "ftyp") {
            val mv = find(b, "mvhd")
            var br = 0L
            if (mv >= 0 && mv + 20 <= b.size) {
                val ts = u32(b, mv + 16)
                val dur = u32(b, mv + 20)
                if (ts > 0 && dur > 0 && total > 0)
                    br = ((total * 8).toDouble() / (dur.toDouble() / ts.toDouble())).toLong()
            }
            return Quality("AAC/M4A", 0, 0, 0, false, br, total)
        }
        // ---------- 兜底：按 Content-Type / 魔数给个中性格式 ----------
        val fmt = when {
            ct?.contains("flac", true) == true -> "FLAC"
            ct?.contains("wav", true) == true -> "WAV"
            ct?.contains("mpeg", true) == true || ct?.contains("mp3", true) == true -> "MP3"
            ct?.contains("mp4", true) == true || ct?.contains("aac", true) == true -> "AAC"
            ct?.contains("ogg", true) == true -> "Ogg"
            ct?.contains("octet-stream", true) == true -> "音频流"
            else -> ct?.substringAfter('/')?.uppercase(Locale.US) ?: "音频"
        }
        return Quality(fmt, 0, 0, 0, false, 0, total)
} catch (e: Throwable) { Robustness.log("InsertLib.parseQuality", e); throw e }
    }

    /** 按请求档位取直链；缺档时先向低档、再向高档找，返回 (url, 实际档位) */
    fun playUrlWithLevel(ssid: String, q: String): Pair<String, String>? {
try {
        val links = entry(ssid)?.playLinks ?: return null
        fun take(k: String): Pair<String, String>? =
            links[k]?.takeIf { it.startsWith("http") }?.let { it to k }
        take(q)?.let { return it }
        val idx = KNOWN.indexOf(q)
        if (idx >= 0) {
            // 缺档时优先往低一档降（请求 hires 只有 exhigh 就给 exhigh），
            // 全都没有再往更高档找，最后才退回任意一条可用直链。
            for (i in idx - 1 downTo 0) take(KNOWN[i])?.let { return it }
            for (i in idx + 1 until KNOWN.size) take(KNOWN[i])?.let { return it }
        } else {
            KNOWN.firstNotNullOfOrNull { take(it) }?.let { return it }
        }
        links.entries.firstOrNull { it.value.startsWith("http") }?.let { return it.value to it.key }
        return null
} catch (e: Throwable) { Robustness.log("InsertLib.playUrlWithLevel", e); throw e }
    }

    fun playUrl(ssid: String, q: String): String? = playUrlWithLevel(ssid, q)?.first

    // ------------------------------------------------------------ 详情页合并

    private fun idMatches(field: String, id: Long): Boolean =
        field.toLongOrNull() == id || (field.isNotBlank() && field == id.toString())

    /**
     * level 数值小的排前面（示例「0 为最前面」），同一首按 JSON 里的
     * 先后顺序稳定排列。26.12.43：索引里可能把同一首歌列多遍（不同 id /
     * 不同档位各一条），这里先按 id + 标题去重，避免详情页出现多遍。
     */
    private fun byLevel(predicate: (Entry) -> Boolean): List<Song> =
        dedupPageSongs(items.filter(predicate).sortedBy { it.level }.map { it.toSong() })

    fun forAlbum(id: Long): List<Song> =
        if (id <= 0L) emptyList() else byLevel { idMatches(it.albumId, id) }

    fun forArtist(id: Long): List<Song> =
        if (id <= 0L) emptyList() else byLevel { idMatches(it.artistId, id) }

    /**
     * 26.12.44：搜索聚合出来的专辑/歌手卡可能没带网易云 id（搜索接口
     * enrichResult=false 时 al.id / ar.id 常常缺失）。用索引里同名的
     * albumId / artistId 补上，点开才走得到网易云详情页、才能插入歌曲。
     */
    private fun idByName(kind: String, name: String): Long {
try {
        val n = name.trim()
        if (n.length < 2) return 0L
        val e = items.firstOrNull {
            val v = if (kind == "artist") it.artistName else it.albumName
            v.trim().equals(n, true)
        } ?: return 0L
        return (if (kind == "artist") e.artistId else e.albumId).toLongOrNull() ?: 0L
} catch (e: Throwable) { Robustness.log("InsertLib.idByName", e); throw e }
    }

    fun albumIdByName(name: String): Long = idByName("album", name)
    fun artistIdByName(name: String): Long = idByName("artist", name)

    /** 按名字命中的插入歌；id 与名字两条路的结果会在 merge 里合并去重 */
    private fun byName(kind: String, name: String): List<Song> {
try {
        val n = name.trim()
        if (n.length < 2) return emptyList()
        return byLevel { e ->
            val v = (if (kind == "artist") e.artistName else e.albumName).trim()
            // 26.12.47：旧版用双向 contains，专辑名「爱」会把一堆不相干
            // 专辑的插入歌混进本页，再叠上按标题移除逻辑就静默删掉原曲。
            // 现在只允许：完全一致，或「索引名足够长且是页面名的子串」
            // （如「因为爱情」⊂「因为爱情 电影原声带」），禁止反向匹配。
            v.equals(n, true) ||
                (v.length >= 4 && n.length > v.length && n.contains(v, true))
        }
} catch (e: Throwable) { Robustness.log("InsertLib.byName", e); throw e }
    }

    /** 26.12.43：歌手页插入歌曲从**第 21 首**开始（首页 20 首网易云之后） */
    const val ARTIST_INSERT_AFTER = 20

    private fun norm(s: String): String = s.trim().lowercase(Locale.ROOT)

    /** 同名同歌手视为同一首歌（去掉空白 / 大小写差异） */
    private fun titleArtistKey(s: Song): String =
        "${norm(s.title)}\u0001${norm(s.artist)}"

    /**
     * 26.12.43：详情页列表去重。
     * ① 网易云按 nmId / ssid 去掉接口重复对象；② 插入歌曲按 ssid 去掉
     * 索引重复条目；③ 最后按「标题+歌手」整体去重，兜住同一首歌被不同
     * 来源（插入 / 网易云 / 不同 id）带进同一页的情况。顺序保持第一份。
     */
    fun dedupPageSongs(list: List<Song>): List<Song> {
try {
        val seenId = HashSet<String>()
        val byId = list.filter { s ->
            // 26.12.47：插入歌一律按 ssid 去重。旧版把带 nmId 的插入歌与
            // 网易云歌曲共用 "nm:id" 键，在线补全过 id 的插入歌会被误删。
            val k = when {
                isInsert(s.ssid) -> s.ssid
                s.nmId > 0L -> "nm:${s.nmId}"
                else -> s.ssid
            }
            seenId.add(k)
        }
        // 26.12.47：**只对插入曲库条目**按「标题+歌手」去重（索引里同一首
        // 歌可能以不同 id / 不同档位列多遍）。网易云曲目只按 id 去重后
        // 全部保留 —— 同名不同 id 的多 Disc、Live/录音室版、伴奏、不同
        // 演唱者都是专辑里原本的歌，旧版在这里整表按标题+歌手去重会把
        // 它们静默删掉，表现就是「有插入歌曲的专辑丢失部分原本歌曲」。
        val seenIns = HashSet<String>()
        return byId.filter { s ->
            if (!isInsert(s.ssid)) true
            else {
                val t = norm(s.title)
                if (t.isEmpty()) true else seenIns.add(titleArtistKey(s))
            }
        }
} catch (e: Throwable) { Robustness.log("InsertLib.dedupPageSongs", e); throw e }
    }

    /**
     * 26.12.25：本地「专辑 / 歌手」页面（按名字分组，没有网易云 id）也要插入。
     * 名字由按 albumId / artistId 补出来的元数据提供，补不到时退按空串跳过。
     */
    fun mergeByName(artist: String, album: String?, base: List<Song>): List<Song> {
try {
        val a = artist.trim()
        val al = album?.trim().orEmpty()
        if (a.isBlank() && al.isBlank()) return base
        val ins = byLevel { e ->
            (al.isBlank() || e.albumName.equals(al, true)) &&
                (a.isBlank() || e.artistName.equals(a, true) ||
                    e.artistName.contains(a, true) || a.contains(e.artistName, true))
        }
        if (ins.isEmpty()) return dedupPageSongs(base)
        val cleanBase = dedupPageSongs(base)
        // 26.12.47：不再因「与插入歌同名」删掉本地专辑/歌手页的原有曲目。
        // 插入歌是额外加入的，原本的歌一首都不能少。
        // 26.12.49：**拼接后必须再整体去重一次**。播放过的插入歌会进
        // queueSongs / snapshots，songsForGroup 的 pool 里就有同一条
        // ins_ 记录；上面 ins 又给了一次 → 同一个 ssid 出现两遍，
        // 详情页 LazyColumn 用 ssid 作 key 会直接抛「Key 已使用」闪退。
        // dedupPageSongs 只对插入曲库条目按「标题+歌手」去重、网易云
        // 曲目只按 id 去重复对象，因此这里既消掉自身重复，又一首原本
        // 歌曲都不删（26.12.47 语义完整保留）。
        return dedupPageSongs(ins + cleanBase)
} catch (e: Throwable) { Robustness.log("InsertLib.mergeByName", e); throw e }
    }

    /**
     * 26.12.43：网易云专辑 / 歌手详情页合并插入歌曲。
     *
     * - **专辑页**：插入歌置于第一首（沿用原有约定）；
     * - **歌手页**：插入歌从**第 21 首**开始（首页 20 首网易云歌曲之后），
     *   翻页追加的歌曲继续排在插入歌之后，不会被顶到前面；
     * - 两侧都先去重：**只按 id 去掉接口里的重复对象**，不再按标题删歌；
     *   26.12.47 修复「有插入歌曲的专辑会丢失部分原本歌曲」；
     * - 26.12.44：额外接受 [name]，id 没命中时按专辑/歌手名兜底命中插入歌；
     * - 26.12.47：id 已命中时名字兜底不再叠加，避免混入其它专辑的插入歌。
     */
    fun merge(kind: String, id: Long, base: List<Song>, name: String = ""): List<Song> {
try {
        // 26.12.44：id 与名字两条路都查 —— 搜索里聚合出来的卡 id 可能与
        // 索引写的 albumId/artistId 对不上，只按 id 就会「这个页面没有插入歌」
        val byId = when (kind) {
            "album" -> forAlbum(id)
            "artist" -> forArtist(id)
            else -> emptyList()
        }
        // 26.12.47：id 已命中就只用 id 结果，别再让名字兜底把其它专辑
        // 的插入歌混进本页；id 没命中才按名字补一次。
        val candidates = if (byId.isNotEmpty()) byId else byId + byName(kind, name)
        val ins = dedupPageSongs(candidates)
        val cleanBase = dedupPageSongs(base)
        if (ins.isEmpty()) return cleanBase
        // 26.12.47：**一首原本歌曲都不删**。旧版用「标题相同」把网易云
        // 曲目整批移除，插入歌与专辑原曲同名（或只是同名不同版本/不同
        // 演唱者）时，原曲就消失了。插入歌是额外曲目，按优先级插入即可；
        // 真正的重复对象已在 dedupPageSongs 里按 id 去掉。
        val rest = cleanBase
        val at = if (kind == "artist") minOf(ARTIST_INSERT_AFTER, rest.size) else 0
        // 26.12.49：同 mergeByName —— 拼接后再整体去重，避免缓存快照 /
        // 翻页残留里混入的 ins_ 条目与 ins 本身同 ssid 造成列表 key 重复闪退。
        return dedupPageSongs(rest.take(at) + ins + rest.drop(at))
} catch (e: Throwable) { Robustness.log("InsertLib.merge", e); throw e }
    }

    // ------------------------------------------------------------ TTML 歌词

    /** lyrics_ttml / lyrics 可能是内嵌文本，也可能是歌词文件 URL；调用点在 IO 线程 */
    fun ttml(ssid: String): String {
try {
        val raw = entry(ssid)?.ttml.orEmpty()
        if (raw.isBlank() || !raw.startsWith("http")) return raw
        lyricUrlCache[raw]?.let { return it }
        return fetchLyricUrl(raw)
} catch (e: Throwable) { Robustness.log("InsertLib.ttml", e); throw e }
    }

    private fun fetchLyricUrl(url: String): String = runCatching {
        Http.client.newCall(
            Request.Builder().url(url).header("User-Agent", INDEX_UA).build()
        ).execute().use { r ->
            if (!r.isSuccessful) return ""
            val body = r.body?.string().orEmpty()
            // 26.12.41：HTML 错误页 / 空响应不进缓存，下轮还能重试
            val t = body.trim()
            if (t.isEmpty() || t.startsWith("<!", true) || t.startsWith("<html", true)) return ""
            lyricUrlCache[url] = body
            body
        }
    }.getOrDefault("")

    /** JSON 歌词对象里的字段：可能是字符串，也可能是 {"lyric":"…"} 这种包装 */
    private fun lyricTextOf(e: kotlinx.serialization.json.JsonElement?): String = when (e) {
        is kotlinx.serialization.json.JsonObject ->
            str(e, "lyric", "lyrics", "text", "content", "value", "url", "link", "name")
        else -> textOf(e)
    }

    private data class Span(val start: Long, val dur: Long, val text: String)
    private data class Para(
        val start: Long, val dur: Long, val text: String, val spans: List<Span>,
    )

    private val P_TAG = Regex("<p\\b([^>]*)>([\\s\\S]*?)</p>", RegexOption.IGNORE_CASE)
    private val SPAN_TAG = Regex("<span\\b([^>]*)>([\\s\\S]*?)</span>", RegexOption.IGNORE_CASE)
    private val ANY_TAG = Regex("<[^>]*>")

    private fun attr(attrs: String, name: String): String? =
        Regex("\\b" + name + "\\s*=\\s*[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE)
            .find(attrs)?.groupValues?.get(1)

    /** TTML 时间：00:00:01.200 / 01:02.345 / 1.2s / 1200ms / 62.3 */
    private fun parseTime(v: String): Long? {
try {
        val s = v.trim()
        if (s.isEmpty()) return null
        if (s.endsWith("ms", true)) return s.dropLast(2).trim().toDoubleOrNull()?.toLong()
        if (s.endsWith("s", true) && !s.endsWith("ms", true))
            return s.dropLast(1).trim().toDoubleOrNull()?.let { (it * 1000).toLong() }
        if (s.contains(":")) {
            val parts = s.split(":").map { it.toDoubleOrNull() ?: return null }
            if (parts.size < 2) return null
            // 末段可能是帧（HH:MM:SS:FF），取前 3 段按 时:分:秒 处理
            val (h, m, sec) = when (parts.size) {
                2 -> Triple(0.0, parts[0], parts[1])
                else -> Triple(parts[0], parts[1], parts[2])
            }
            return ((h * 3600 + m * 60 + sec) * 1000).toLong()
        }
        return s.toDoubleOrNull()?.let { (it * 1000).toLong() }
} catch (e: Throwable) { Robustness.log("InsertLib.parseTime", e); throw e }
    }

    private fun clean(s: String, trimEdges: Boolean = true): String {
try {
        val v = ANY_TAG.replace(s, "")
            .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'")
            .replace(Regex("\\s+"), " ")
        // TTML 的 <span> 常把词间空格放在文本尾部（"cause "），trim 掉会让
        // "Be"+"cause"+"of love" 粘成 "Becauseof love"。逐字轨保留首尾空白。
        return if (trimEdges) v.trim() else v
} catch (e: Throwable) { Robustness.log("InsertLib.clean", e); throw e }
    }

    private fun lrcTag(ms: Long): String {
try {
        val t = ms.coerceAtLeast(0)
        return "[%02d:%02d.%02d]".format(t / 60000, (t / 1000) % 60, (t % 1000) / 10)
} catch (e: Throwable) { Robustness.log("InsertLib.lrcTag", e); throw e }
    }

    /**
     * TTML → (LRC, YRC)。每个 <p> 是一行；<span begin/end> 生成逐字时间轴，
     * 没有 span 时退化成「整行一个字组」，新版逐字渲染照样能显示。
     */
    fun parseTtml(raw: String): Pair<String, String> {
try {
        if (raw.isBlank() || !raw.contains("<p", true)) return "" to ""
        val paras = ArrayList<Para>()
        for (m in P_TAG.findAll(raw)) {
            val attrs = m.groupValues[1]
            val start = attr(attrs, "begin")?.let { parseTime(it) } ?: continue
            val end = attr(attrs, "end")?.let { parseTime(it) }
            val inner = m.groupValues[2]
            val spans = ArrayList<Span>()
            for (sm in SPAN_TAG.findAll(inner)) {
                val ss = attr(sm.groupValues[1], "begin")?.let { parseTime(it) } ?: continue
                val se = attr(sm.groupValues[1], "end")?.let { parseTime(it) }
                val txt = clean(sm.groupValues[2], trimEdges = false)
                if (txt.isEmpty()) continue
                spans += Span(ss, (se?.minus(ss))?.coerceAtLeast(1L) ?: 0L, txt)
            }
            val text = if (spans.isNotEmpty()) spans.joinToString("") { it.text } else clean(inner)
            if (text.isBlank()) continue
            paras += Para(start, (end?.minus(start))?.coerceAtLeast(1L) ?: 0L, text, spans)
        }
        if (paras.isEmpty()) return "" to ""
        val fixed = paras.mapIndexed { i, p ->
            val d = if (p.dur > 0) p.dur
            else ((paras.getOrNull(i + 1)?.start?.minus(p.start))?.coerceAtLeast(1L) ?: 3000L)
            p.copy(dur = d)
        }
        val lrc = buildString {
            fixed.forEach { append(lrcTag(it.start)).append(it.text).append('\n') }
        }
        val yrc = buildString {
            fixed.forEach { p ->
                append('[').append(p.start).append(',').append(p.dur).append(']')
                if (p.spans.isEmpty()) {
                    append('(').append(p.start).append(',').append(p.dur).append(",0)").append(p.text)
                } else {
                    p.spans.forEach { sp ->
                        val d = if (sp.dur > 0) sp.dur
                        else (p.start + p.dur - sp.start).coerceAtLeast(1L)
                        append('(').append(sp.start).append(',').append(d).append(",0)").append(sp.text)
                    }
                }
                append('\n')
            }
        }
        return lrc to yrc
} catch (e: Throwable) { Robustness.log("InsertLib.parseTtml", e); throw e }
    }

    /**
     * 26.12.41：给播放链路的**统一歌词入口**，返回 (标准 LRC, 逐字 YRC)。
     *
     * `lyrics` 字段可能是：内嵌 TTML、内嵌 LRC / 纯文本、或指向歌词 JSON /
     * LRC 文件的链接。以前只认 TTML（要求含 `<p`），链接回来的是网易云
     * `/lyric`、`/lyric/new` 这类 JSON 时一行歌词都解析不出来 —— 这就是
     * 「本地歌词试读失败、乱读」：JSON 要么被丢掉，要么被当纯文本逐行铺开。
     *
     * 现在按内容判别：TTML → parseTtml；JSON → 抽 yrc / lrc / lyric / lyrics
     * 并保留字级时间轴；LRC / 纯文本 → 归一化 + 无时间戳补轴；最后都生成
     * 一份整行 YRC，保证新版歌词页有逐字模型而不是空。
     */
    fun lyricTracks(ssid: String): Pair<String, String> {
try {
        val raw = ttml(ssid)
        if (raw.isBlank()) return "" to ""
        return lyricTracksFrom(raw)
} catch (e: Throwable) { Robustness.log("InsertLib.lyricTracks", e); throw e }
    }

    private fun lyricTracksFrom(raw: String): Pair<String, String> {
try {
        val t = raw.trim()
        // ① TTML（<p begin=…>）
        if (t.contains("<p", true)) return parseTtml(raw)
        // ② JSON：网易云 /lyric、/lyric/new 响应或 {"lyrics":"[mm:ss]…"}
        if (t.startsWith("{")) {
            val obj = runCatching {
                Http.json.parseToJsonElement(t) as? JsonObject
            }.getOrNull()
            if (obj != null) {
                val yrcRaw = lyricTextOf(obj["yrc"])
                val lrcRaw = lyricTextOf(obj["lrc"])
                val plain = listOf("lyrics", "lyric", "text", "content")
                    .firstNotNullOfOrNull { lyricTextOf(obj[it]).takeIf { x -> x.isNotBlank() } }
                    .orEmpty()
                var lrc = runCatching { LyricNormalize.normalize(lrcRaw) }.getOrDefault("")
                if (lrc.isBlank()) lrc = runCatching { LyricNormalize.normalize(plain) }.getOrDefault("")
                if (lrc.isBlank()) lrc = runCatching { LyricNormalize.normalize(yrcRaw) }.getOrDefault("")
                lrc = timedLrc(lrc)
                if (lrc.isBlank()) return "" to ""
                val hasWord = yrcRaw.isNotBlank() && runCatching {
                    WordLyricParser.parseYrc(yrcRaw).any { !it.meta && it.text.isNotBlank() }
                }.getOrDefault(false)
                return lrc to (if (hasWord) yrcRaw else lrcToYrc(lrc))
            }
        }
        // ③ 普通 LRC / 纯文本 / 识别不出的 JSON（交给归一化丢弃，绝不原样显示）
        val lrc = timedLrc(runCatching { LyricNormalize.normalize(raw) }.getOrDefault(""))
        if (lrc.isBlank()) return "" to ""
        return lrc to lrcToYrc(lrc)
} catch (e: Throwable) { Robustness.log("InsertLib.lyricTracksFrom", e); throw e }
    }

    /** 无时间戳的纯文本歌词补递增时间轴，否则滚动歌词没有行可定位 */
    private fun timedLrc(lrc: String): String {
try {
        if (lrc.isBlank()) return ""
        if (Regex("""\[\d{1,3}:\d{2}""").containsMatchIn(lrc)) return lrc
        val lines = lrc.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !LyricNormalize.isStructuredLine(it) }
        if (lines.isEmpty()) return ""
        return lines.mapIndexed { i, line ->
            val sec = i * 5
            "[%02d:%02d.00]%s".format(sec / 60, sec % 60, line)
        }.joinToString("\n")
} catch (e: Throwable) { Robustness.log("InsertLib.timedLrc", e); throw e }
    }

    /** 行级 LRC → 整行一个字组的 YRC，逐字模型不会空 */
    private fun lrcToYrc(lrc: String): String {
try {
        val rows = runCatching { WordLyricParser.parseLrc(lrc) }.getOrDefault(emptyList())
        if (rows.isEmpty()) return ""
        return buildString {
            rows.forEachIndexed { i, (start, text) ->
                val dur = ((rows.getOrNull(i + 1)?.first ?: (start + 4000L)) - start)
                    .coerceAtLeast(1L)
                append('[').append(start).append(',').append(dur).append(']')
                append('(').append(start).append(',').append(dur).append(",0)")
                append(text).append('\n')
            }
        }
} catch (e: Throwable) { Robustness.log("InsertLib.lrcToYrc", e); throw e }
    }
}
