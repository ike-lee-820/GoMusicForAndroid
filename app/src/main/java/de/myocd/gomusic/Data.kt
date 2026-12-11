package de.myocd.gomusic

import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

@Serializable
data class Song(
    val ssid: String,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val coverUrl: String? = null,
    /** 26.11.95：以下两项是旧曲库源站的仓库元数据，仅为兼容历史快照保留，
     * 不再对应任何在线仓库 / 代理，应用也不会拿它们去拼请求。 */
    val repoName: String? = null,
    val owner: String? = null,
    /** 曲库来源：[SRC_LOCAL] 本地（设备文件 / 已下载 / 导入歌单） / [SRC_NETEASE] 网易云 */
    val source: String = SRC_LOCAL,
    /** 网易云歌曲 id（source = [SRC_NETEASE] 时有效） */
    val nmId: Long = 0,
    /** 网易云专辑 id（点封面时直接开网易云专辑页，不再到本地库查） */
    val nmAlbumId: Long = 0,
    /** 网易云歌手 id（点歌手时直接开网易云歌手页） */
    val nmArtistId: Long = 0,
    /**
     * MV id（0 = 没有 MV）。
     *
     * 网易云歌曲的 mv 字段就是 MV 的 id；为 0 表示这首歌没有 MV，
     * 播放器功能栏据此决定是否显示 MV 按钮。
     * 本地文件没有 MV 数据源，默认 0。
     */
    val mvId: Long = 0,
    /** 26.11.34：设备本地音频文件 Uri（source = device 时有效），播放器直接用它播放 */
    val audioUri: String? = null,
)

@Serializable
data class ArtistInfo(val image: String? = null, val bio: String? = null)

data class SongDetail(
    val ssid: String,
    val lyrics: String,
    val cover: String?,
    /** 音质 -> 播放地址数组（多段文件按顺序） */
    val audio: Map<String, List<String>>,
)

data class LrcLine(val timeMs: Long, val text: String)

/**
 * 一行歌词（逻辑行）：原句 + 可选的译文。
 *
 * 歌词有两种来源译文：
 * 1. 自带翻译 —— 原文与译文两句时间完全相同，第二句就是第一句的译文；
 * 2. 接口翻译 —— [Translate] 整篇翻出来的，按逻辑行顺序对齐。
 *
 * 渲染时 [text] 会跟着播放高亮，[trans] 永远不高亮；
 * 点 [trans] 与点 [text] 行为一致，都是跳到 [timeMs]。
 */
data class LyricRow(
    /** 原句在原始歌词行里的下标：播放位置是按原始行算的，要靠它换算 */
    val index: Int,
    /** 原句时间，< 0 表示这行没有时间轴 */
    val timeMs: Long,
    /** 原句 */
    val text: String,
    /** 译文，null = 没有译文 */
    val trans: String? = null,
)

/**
 * 非中文书写系统的字符：拉丁、西里尔、日文假名、韩文、希腊、阿拉伯、泰文。
 *
 * 用来判断「这首歌的歌词是不是外文的」——只有外文歌词才需要翻译按钮，
 * 中文歌不需要。CJK 统一表意文字（含汉字与日文汉字）不算。
 */
private val NON_CHINESE_RE = Regex(
    "[A-Za-z\u00C0-\u024F\u0370-\u03FF\u0400-\u04FF"
        + "\u3040-\u30FF\u31F0-\u31FF\uAC00-\uD7AF"
        + "\u0600-\u06FF\u0900-\u097F\u0E00-\u0E7F]",
)

/** 这句歌词是否含有非中文部分 */
fun hasNonChinese(s: String): Boolean = NON_CHINESE_RE.containsMatchIn(s)

/**
 * 作词 / 作曲 / 编曲 / 制作这类标注行里的字（简体与繁体各四个）。
 *
 * 这些行几乎都带英文人名（「作曲 : John Doe」「编曲 : XXX」），
 * 会把整篇误判成外文歌词、白白多出一个翻译按钮。
 * 判断「要不要翻译」时先把它们排除掉。
 */
private val CREDIT_CHARS = charArrayOf('词', '詞', '曲', '麯', '编', '編', '制', '製')

/** 是否是「词 / 曲 / 编 / 制」这类标注行 */
private fun isCreditLine(s: String): Boolean = s.any { it in CREDIT_CHARS }

/** 是否含冒号（半角或全角）：「作词 : xxx」这类标注行，不属于歌词正文 */
private fun hasColon(s: String): Boolean = s.contains(':') || s.contains('：')

/**
 * 歌词正文的行下标。
 *
 * 含冒号的标注行把歌词切成若干段，真正要判断的只有其中**最长**的一段。
 * 例（①⑦ 是标注行，③④⑥ 是普通行）：
 *
 * ```
 * aaa:bbb    ①
 * song:xxx   ②
 * text       ③
 * text       ④
 * ggg:jjnn   ⑤
 * text       ⑥
 * lyric:xxx  ⑦
 * ```
 *
 * 标注行是 ①②⑤⑦，切成 (②,⑤)=③④ 与 (⑤,⑦)=⑥ 两段；取较长的 ③④，
 * ⑥ 要忽略 —— 它是两个尾部标注之间的夹缝，不是正文。
 *
 * 一条标注行都没有时（很多歌词没有作词作曲），整篇都算正文。
 */
fun lyricBodyIndexes(rows: List<LyricRow>): Set<Int> {
try {
    val n = rows.size
    if (n == 0) return emptySet()
    val marks = rows.indices.filter { hasColon(rows[it].text) }
    if (marks.isEmpty()) return rows.indices.toSet()
    var best: List<Int> = emptyList()
    val bounds = listOf(-1) + marks + listOf(n)
    for (k in 0 until bounds.size - 1) {
        val a = bounds[k] + 1
        val b = bounds[k + 1] // 不含
        val seg = (a until b).filter { !hasColon(rows[it].text) }
        if (seg.size > best.size) best = seg
    }
    return best.toSet()
} catch (e: Throwable) { Robustness.log("Data.lyricBodyIndexes", e); throw e }
}

/**
 * 需要翻译的行下标：在正文段内、不是标注行、且确实含非中文。
 *
 * 纯中文的句子不在这里面 —— 它们本来就不需要译文，也不该被提交给 AI。
 */
fun computeTransTargets(rows: List<LyricRow>): Set<Int> =
    lyricBodyIndexes(rows)
        .filter { i -> !isCreditLine(rows[i].text) && hasNonChinese(rows[i].text) }
        .toSet()

/**
 * 是否显示翻译按钮。
 *
 * 只在上面算出的正文段里判断，标注行（含冒号）和尾部夹缝都不算；
 * 并且外语句子不足正文的 10% 时不显示 —— 只有个别英文单词或人名的
 * 中文歌不该多出一个翻译按钮。
 */
fun lyricNeedsTranslation(rows: List<LyricRow>): Boolean {
try {
    val body = lyricBodyIndexes(rows)
    if (body.isEmpty()) return false
    val targets = computeTransTargets(rows)
    if (targets.isEmpty()) return false
    return targets.size * 10 >= body.size
} catch (e: Throwable) { Robustness.log("Data.lyricNeedsTranslation", e); throw e }
}

/**
 * 把原始歌词行整理成逻辑行。
 *
 * 自带翻译的歌词里，原句和译文两句的时间完全相同：
 * 第一句视为原句（会高亮），第二句视为它的译文（不高亮），两行合成一个逻辑行。
 *
 * 时间 < 0 的纯文本歌词不参与配对 —— 那种情况每行时间都一样，
 * 整篇会被误判成「一行原文一行译文」。
 *
 * [trans] 是接口翻译的结果，按逻辑行顺序对齐。
 */
fun buildLyricRows(lines: List<LrcLine>, trans: List<String>? = null): List<LyricRow> {
try {
    val out = ArrayList<LyricRow>(lines.size)
    var i = 0
    while (i < lines.size) {
        val a = lines[i]
        val b = lines.getOrNull(i + 1)
        if (a.timeMs >= 0 && b != null && b.timeMs == a.timeMs) {
            out.add(LyricRow(i, a.timeMs, a.text, b.text.trim().takeIf { it.isNotEmpty() }))
            i += 2
        } else {
            out.add(LyricRow(i, a.timeMs, a.text, null))
            i += 1
        }
    }
    if (trans == null) return out
    return out.mapIndexed { k, r ->
        if (r.trans != null) r
        else r.copy(trans = trans.getOrNull(k)?.trim()?.takeIf { it.isNotEmpty() })
    }
} catch (e: Throwable) { Robustness.log("Data.buildLyricRows", e); throw e }
}

/**
 * 26.11.95：通用 HTTP / JSON 工具，不再指向任何曲库源站。
 *
 * 旧曲库源站的 API 客户端（/api/songs、/api/song/:id、/api/lyric、
 * /api/proxy/raw…）已整组删除，应用在线曲库只剩网易云（[Netease]），
 * 其余全部是设备本地文件 / 已下载文件 / 还原字符导入的歌单。
 * 这里只保留与曲库无关的 OkHttp 客户端、JSON 解析、URL 归一化与字节下载。
 */
object Http {
    val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    /**
     * IPv4 优先：部分 WiFi 下 IPv6 不通、或路由器过早回收连接，
     * 会抛 "Software caused connection abort"，优先解析 IPv4 可规避。
     */
    private val ipv4First = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
try {
            val all = try {
                InetAddress.getAllByName(hostname).toList()
            } catch (e: Exception) {
                throw UnknownHostException("$hostname: ${e.message}")
            }
            if (all.isEmpty()) throw UnknownHostException(hostname)
            return all.sortedBy { if (it is Inet4Address) 0 else 1 }
} catch (e: Throwable) { Robustness.log("Data.lookup", e); throw e }
        }
    }

    /**
     * 接口请求专用：短超时、快失败。
     *
     * 以前整条链共用一个 60s callTimeout 的客户端，服务端一慢，点一首歌
     * 光等一个请求就要一分钟，界面看起来就是「点了没反应」。接口请求统一
     * 收到 4/10/15s，OkHttp 层的自动重试也关掉（避免两层重试叠起来更慢）。
     * 并发从默认 5 提到 16，批量取地址不排队。
     */
    val client: OkHttpClient = OkHttpClient.Builder()
        .devLogged()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .dns(ipv4First)
        .apply {
            dispatcher(
                Dispatcher().apply {
                    maxRequests = 128
                    maxRequestsPerHost = 32
                }
            )
        }
        .build()

    /**
     * 下载专用：整次调用不设总时限，避免歌曲 / APK 下到一半被 callTimeout 截断。
     * 其余参数继承自 [client]，保持连接复用。
     */
    val downloadClient: OkHttpClient = client.newBuilder()
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /** 音质从高到低的已知排序，未知键排在最后（只用于本地已下载音质） */
    private val ORDER = listOf("normal", "high", "low", "extreme", "source", "lossless")
    fun rank(k: String): Int = ORDER.indexOf(k).let { if (it < 0) 99 else it }

    /**
     * 26.11.95：旧曲库源站已彻底移除，只接受完整 URL / data: / file:。
     * 根相对路径（旧曲库源站返回的 /api/...）一律丢弃，不再拼到任何域名。
     */
    fun abs(u: String?): String? = when {
        u.isNullOrBlank() -> null
        u.startsWith("http") || u.startsWith("data:") || u.startsWith("file:") -> u
        else -> null
    }

    /** 下载到输出流；[onProgress] 回调 (已读字节, 总字节，-1 表示未知) */
    fun fetch(url: String, out: OutputStream, onProgress: ((Long, Long) -> Unit)? = null) {
try {
        val req = Request.Builder().url(url).build()
        downloadClient.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body ?: throw IOException("空响应")
            val total = body.contentLength()
            body.byteStream().use { input ->
                if (onProgress == null) {
                    input.copyTo(out)
                    return
                }
                val buf = ByteArray(64 * 1024)
                var read = 0L
                var last = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    read += n
                    if (read - last >= 128 * 1024) {
                        last = read
                        onProgress(read, total)
                    }
                }
                onProgress(read, total)
            }
        }
} catch (e: Throwable) { Robustness.log("Data.fetch", e); throw e }
    }

    fun bytes(url: String): ByteArray? = try {
        val req = Request.Builder().url(url).header("Connection", "close").build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) null else r.body?.bytes()
        }
    } catch (e: Exception) {
        null
    }

}

/** 标签中文名，未知键原样显示 */
fun qualityLabel(k: String): String = when (k) {
    "standard" -> "标准"
    "higher" -> "较高"
    "exhigh" -> "极高"
    "lossless" -> "无损"
    "high" -> "高品质"
    "normal" -> "标准"
    "low", "saver", "economy", "lite" -> "省流"
    // 高规格音质
    "hires" -> "Hi-Res"
    "jyeffect" -> "高清臻音"
    "dolby" -> "杜比全景声"
    "vivid" -> "臻音全景声"
    "jymaster" -> "超清母带"
    "sky" -> "沉浸环绕声"
    else -> k
}

fun parseLrc(t: String): List<LrcLine> {
try {
    val re = Regex("\\[(\\d+):(\\d+)(?:[.:](\\d+))?\\]")
    val out = mutableListOf<LrcLine>()
    for (line in t.lines()) {
        // 26.12.10：容器标签里混进来的 YRC / JSON 行不是 LRC，直接跳过
        if (LyricNormalize.isStructuredLine(line)) continue
        val ms = re.findAll(line).toList()
        if (ms.isEmpty()) continue
        val text = line.replace(re, "").trim()
        for (m in ms) {
            val mm = m.groupValues[1].toLong()
            val ss = m.groupValues[2].toLong()
            val fr = m.groupValues[3]
            val f = if (fr.isEmpty()) 0L else fr.padEnd(3, '0').take(3).toLong()
            out += LrcLine(mm * 60000 + ss * 1000 + f, text)
        }
    }
    return out.filter { it.text.isNotEmpty() }.sortedBy { it.timeMs }
} catch (e: Throwable) { Robustness.log("Data.parseLrc", e); throw e }
}

/** 有时间戳按 LRC 解析，否则当作纯文本逐行显示（timeMs = -1） */
fun lyricLines(t: String): List<LrcLine> {
try {
    // 26.12.10：最后一律归一化 —— yrc/JSON 文本转成标准 LRC，识别不出的
    // 结构化数据丢弃。以前这段 JSON 会被 ensureTimed 补个时间轴，然后以
    // 大字铺满歌词页（本地音乐歌词解析错误）。
    val safe = runCatching { LyricNormalize.normalize(t) }.getOrDefault(t)
    // 26.11.92：单句 "Music"（M 大写）是前奏/间奏/尾奏标记，不进歌词列表
    val p = parseLrc(safe).filterNot { it.text.trim() == "Music" }
    if (p.isNotEmpty()) return p
    return safe.lines().map { it.trim() }
        .filter { it.isNotEmpty() && it != "Music" && !LyricNormalize.isStructuredLine(it) }
        .map { LrcLine(-1, it) }
} catch (e: Throwable) { Robustness.log("Data.lyricLines", e); throw e }
}

/**
 * 封面高清化。
 *
 * 之前所有网易云封面统一拼 `?param=300y300`：列表小图够用，但播放器/专辑页
 * 的大封面在 3x 高分屏上要 900px 以上，300px 被放大三倍就明显发糊。
 * 更糟的是上游有些接口返回的 picUrl 自带 `?param=100y100`，旧逻辑遇到「已带 ?」
 * 就原样保留，等于把小图直接端上来 —— 这就是「所有封面都模糊」的主因。
 *
 * 现在统一强制升到 [size]（默认 1000）：
 * - 去掉已有的 param / thumbnail / imageView2 / imageMogr2 缩略参数
 * - 网易云图床（126.net）补 `param=宽y高`；其它图床只在原本带 param 时才补
 * - QQ 音乐路径里的 `T003R500x500M000...` 同步升级
 * - 本地路径 / data: URI / 其它业务参数（如本地 cover.webp 的 o=）原样保留
 *
 * 只影响 URL，不改变缓存逻辑：URL 变了，旧的 300y300 缓存不会命中，
 * 会自动重新下一张高清图，无需手动清缓存。
 */
fun hdCoverUrl(u: String?, size: Int = 1600): String? {
try {
    if (u.isNullOrBlank()) return null
    if (!u.startsWith("http")) return u
    val i = u.indexOf('?')
    val base = if (i < 0) u else u.substring(0, i)
    val query = if (i < 0) "" else u.substring(i + 1)
    val kept = query.split("&").filterNot { p ->
        p.isEmpty() || p.startsWith("param=") || p.startsWith("thumbnail") ||
            p.startsWith("imageView2") || p.startsWith("imageMogr2")
    }.toMutableList()
    // 26.11.55：网易云图片统一改写成调用方需要的档位。旧版写死
    // ?param=1000y1000，把 2769×2250 的原图降成小图，播放器大封面
    // 在 3x 屏上放大近三倍就发糊；同时早期 300×300 的缓存会被一直复用。
    // 现在大图传 2000、列表小图传 500，尺寸由用途决定。
    val isNm = base.contains("126.net")
    if (isNm || query.contains("param=")) kept.add(0, "param=${size}y${size}")
    // QQ 图 R500x500M 这类只在原尺寸较小时放大，不把大图改小
    val newBase = Regex("""R(\d+)x(\d+)M""").replace(base) { m ->
        val w = m.groupValues[1].toIntOrNull() ?: 0
        if (w in 1 until size) "R${size}x${size}M" else m.value
    }
    return if (kept.isEmpty()) newBase else "$newBase?${kept.joinToString("&")}"
} catch (e: Throwable) { Robustness.log("Data.hdCoverUrl", e); throw e }
}

/** 图片模型：data: URI 解码为字节，本地文件/Uri 直接加载，其余补全为绝对地址 */
fun imageModel(u: String?): Any? {
try {
    if (u.isNullOrBlank()) return null
    if (u.startsWith("data:")) {
        val i = u.indexOf("base64,")
        if (i < 0) return null
        return runCatching { Base64.decode(u.substring(i + 7), Base64.DEFAULT) }.getOrNull()
    }
    if (u.startsWith("content://") || u.startsWith("file://")) return android.net.Uri.parse(u)
    // 只有确实存在的本地绝对路径才当文件；
    // 26.11.95：旧曲库源站移除后，根相对封面路径直接丢弃，不再拼域名
    if (u.startsWith("/")) {
        val f = java.io.File(u)
        if (f.exists()) return f
    }
    return Http.abs(u)
} catch (e: Throwable) { Robustness.log("Data.imageModel", e); throw e }
}
