package de.myocd.gomusic

import android.content.Context
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Request

/** 26.12.19：无感插入曲库（索引歌曲）的来源标记与 ssid 前缀 */
const val SRC_INSERT = "insert"
const val INSERT_PREFIX = "ins_"

/**
 * 26.12.18：「插入曲库」。
 *
 * 从一个公开的 index.json 拉取一批**自带播放直链**的歌曲，插进曲库参与
 * 搜索、按 albumId / artistId 插进对应网易云专辑 / 歌手详情页，并用 TTML
 * 歌词生成 LRC + 逐字 YRC。索引原文持久化在 Prefs，离线 / 服务重启后
 * 依然能列出歌曲与歌词，不依赖每次联网。
 *
 * 解析用 JsonElement 手写而不用 @Serializable：示例里 level / albumId 是
 * 字符串，实际索引可能是数字；playLinks 的值可能是直链、数组或对象；
 * 顶层可能是单对象、数组或 {"songs":[...]}。逐字段放宽才不会被类型差异卡住。
 */
object InsertLib {
    const val DEFAULT_URL =
        "https://cloud.iobit.de5.net/d/d3f17c4d2faae5d4c0f154baca43f075b/index.json"

    /** 已知档位顺序：播放/下载找不到精确档位时按这个顺序降级 */
    private val KNOWN = listOf(
        "standard", "higher", "exhigh", "lossless", "hires",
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
    fun ensure(ctx: Context) {
        val p = Prefs(ctx)
        val raw = p.insertLibRaw
        val names = p.insertLibNames
        if (raw == loadedRaw && names == loadedNames) return
        load(raw, names)
    }

    fun load(raw: String, namesJson: String = ""): List<Entry> {
        loadedRaw = raw
        loadedNames = namesJson
        val names = runCatching {
            Http.json.decodeFromString<Map<String, String>>(namesJson.ifBlank { "{}" })
        }.getOrDefault(emptyMap())
        items = runCatching { parse(raw, names) }.getOrDefault(emptyList())
        return items
    }

    fun entries(): List<Entry> = items
    fun count(): Int = items.size
    fun all(): List<Song> = items.map { it.toSong() }
    private fun entry(ssid: String): Entry? = items.firstOrNull { it.ssid == ssid }

    /** 名字缓存：按 id 补出来的专辑名 / 歌手名 / 封面，避免重启后重复查接口 */
    fun namesFromJson(): Map<String, String> = runCatching {
        Http.json.decodeFromString<Map<String, String>>(loadedNames.ifBlank { "{}" })
    }.getOrDefault(emptyMap())

    fun applyNames(extra: Map<String, String>): Map<String, String> {
        val merged = namesFromJson() + extra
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

    // ------------------------------------------------------------ JSON 解析

    private fun parse(raw: String, names: Map<String, String>): List<Entry> {
        if (raw.isBlank()) return emptyList()
        // 项目用的 kotlinx.serialization 版本没有 Json.parseToJsonElement 扩展，
        // 用 JsonElement 的反序列化入口解析，行为一致且无需额外 import。
        val root: JsonElement = Http.json.decodeFromString<JsonElement>(raw)
        val arr: List<JsonElement> = when {
            root is JsonArray -> root.toList()
            root is JsonObject -> {
                val nested = listOf("songs", "list", "data", "items", "tracks", "music")
                    .asSequence()
                    .mapNotNull { root[it] }
                    .firstOrNull()
                when {
                    nested is JsonArray -> nested.toList()
                    nested is JsonObject -> listOf(nested)
                    // 有些索引是 {"d01":{...},"d02":{...}} 这种按 id 索引的 map
                    root["songName"] == null && root.values.all { it is JsonObject } ->
                        root.values.toList()
                    else -> listOf(root)
                }
            }
            else -> emptyList()
        }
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
                ttml = str(o, "lyrics_ttml", "lyricsTtml", "ttml", "lyric_ttml", "lyrics"),
                artistName = str(o, "artistName", "artist", "singer", "arName")
                    .ifBlank { names["r$artistId"].orEmpty() },
                albumName = str(o, "albumName", "album", "alName")
                    .ifBlank { names["a$albumId"].orEmpty() },
                cover = str(o, "cover", "coverUrl", "picUrl", "albumPicUrl", "image")
                    .takeIf { it.isNotBlank() } ?: names["c$albumId"]?.takeIf { it.isNotBlank() },
            )
        }.filter { it.playLinks.isNotEmpty() }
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
        val m = field(o, *names) as? JsonObject ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        m.forEach { (k, v) ->
            val t = textOf(v)
            if (t.isNotBlank()) out[k] = t
        }
        return out
    }

    // ------------------------------------------------------------ 音质 / 播放

    /** 这首歌实际提供的档位（按已知档位顺序排，未知档位排后面） */
    fun levels(ssid: String): List<String> {
        val keys = entry(ssid)?.playLinks?.keys ?: return emptyList()
        return KNOWN.filter { it in keys } + keys.filter { it !in KNOWN }.sorted()
    }

    /** 音质菜单标签：优先用索引里 audioQuality 给的中文名 */
    fun label(ssid: String?, q: String): String =
        ssid?.let { entry(it)?.audioQuality?.get(q)?.takeIf { v -> v.isNotBlank() } }
            ?: nmLevelLabel(q)

    /** 给下载弹窗用：这批歌里第一个索引条目提供的中文标签 */
    fun labelFor(songs: List<Song>, q: String): String =
        songs.firstOrNull { isInsert(it.ssid) }?.let { label(it.ssid, q).takeIf { v -> v != nmLevelLabel(q) } }
            ?: nmLevelLabel(q)

    /** 按请求档位取直链；缺档时先向低档、再向高档找，返回 (url, 实际档位) */
    fun playUrlWithLevel(ssid: String, q: String): Pair<String, String>? {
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
    }

    fun playUrl(ssid: String, q: String): String? = playUrlWithLevel(ssid, q)?.first

    // ------------------------------------------------------------ 详情页合并

    private fun idMatches(field: String, id: Long): Boolean =
        field.toLongOrNull() == id || (field.isNotBlank() && field == id.toString())

    /**
     * level 数值小的排前面（示例「0 为最前面」），插入歌曲整体置于详情
     * 原有曲目前，同一首按 JSON 里的先后顺序稳定排列。
     */
    private fun byLevel(predicate: (Entry) -> Boolean): List<Song> =
        items.filter(predicate).sortedBy { it.level }.map { it.toSong() }

    fun forAlbum(id: Long): List<Song> =
        if (id <= 0L) emptyList() else byLevel { idMatches(it.albumId, id) }

    fun forArtist(id: Long): List<Song> =
        if (id <= 0L) emptyList() else byLevel { idMatches(it.artistId, id) }

    /** 网易云专辑 / 歌手详情页：把插入歌曲接在原有结果前面 */
    fun merge(kind: String, id: Long, base: List<Song>): List<Song> {
        val ins = when (kind) {
            "album" -> forAlbum(id)
            "artist" -> forArtist(id)
            else -> emptyList()
        }
        if (ins.isEmpty()) return base
        val seen = ins.mapTo(HashSet()) { it.ssid }
        return ins + base.filterNot { it.ssid in seen }
    }

    // ------------------------------------------------------------ TTML 歌词

    /** lyrics_ttml 可能是内嵌文本，也可能是一个 URL；调用点在 IO 线程 */
    fun ttml(ssid: String): String {
        val raw = entry(ssid)?.ttml.orEmpty()
        if (raw.isBlank()) return ""
        if (!raw.startsWith("http")) return raw
        return runCatching {
            Http.client.newCall(Request.Builder().url(raw).build()).execute().use { r ->
                if (!r.isSuccessful) "" else r.body?.string().orEmpty()
            }
        }.getOrDefault("")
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
    }

    private fun clean(s: String, trimEdges: Boolean = true): String {
        val v = ANY_TAG.replace(s, "")
            .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'")
            .replace(Regex("\\s+"), " ")
        // TTML 的 <span> 常把词间空格放在文本尾部（"cause "），trim 掉会让
        // "Be"+"cause"+"of love" 粘成 "Becauseof love"。逐字轨保留首尾空白。
        return if (trimEdges) v.trim() else v
    }

    private fun lrcTag(ms: Long): String {
        val t = ms.coerceAtLeast(0)
        return "[%02d:%02d.%02d]".format(t / 60000, (t / 1000) % 60, (t % 1000) / 10)
    }

    /**
     * TTML → (LRC, YRC)。每个 <p> 是一行；<span begin/end> 生成逐字时间轴，
     * 没有 span 时退化成「整行一个字组」，新版逐字渲染照样能显示。
     */
    fun parseTtml(raw: String): Pair<String, String> {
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
    }

    /** 给播放链路：返回 (标准 LRC, 逐字 YRC) */
    fun lyricTracks(ssid: String): Pair<String, String> = parseTtml(ttml(ssid))
}
