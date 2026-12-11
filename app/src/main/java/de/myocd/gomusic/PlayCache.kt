package de.myocd.gomusic

import android.content.Context
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.database.StandaloneDatabaseProvider
import java.io.File

/**
 * 26.12.34：播放缓存现在要同时装下「整首当前 + 整首下一首」。
 * [PreCache] 会主动把两首补完，切歌时这里只收敛到 [keepUrls]，
 * 不再无条件删掉上一首（否则刚缓存好的下一首会被误删）。
 *
 * 播放缓存：边播边缓存整首。
 *
 * 之前是「先把整首下载完，再交给播放器读文件」—— 播一首要先等它下完，
 * 大文件等得明显。现在改成 [SimpleCache] + CacheDataSource：播放器一开始读，
 * 数据同时写进缓存，播到哪儿就缓存到哪儿，顺序播完即整首落盘。
 * 听一半切歌只会缓存一半，但切歌时会立刻清掉，不会留残缺文件占空间。
 *
 * 只保留一首：开始播新音源（切歌或换音质）时，立刻删掉上一个音源的缓存。
 */
object PlayCache {
    private const val DIR = "playcache"
    /** 上限：两首 Hi-Res 可能各几百 MB，留余量给切歌瞬间三首共存，LRU 自动淘汰 */
    private const val MAX_BYTES = 900L * 1024 * 1024

    private var cache: SimpleCache? = null

    /** 当前正在用的音源地址 */
    @Volatile
    private var curUrl: String? = null
    /** 上一首的音源地址，等真正切歌后再删 */
    @Volatile
    private var prevUrl: String? = null

    /** 26.12.34：[PreCache] 指定的「当前 + 下一首」保留集合 */
    @Volatile
    private var keepUrls: Set<String> = emptySet()

    /** ssid → ResolvingDataSource 解析出的真实直链，预缓存按 ssid 直接取 */
    private val resolved = java.util.concurrent.ConcurrentHashMap<String, String>()

    @Synchronized
    fun get(ctx: Context): SimpleCache {
try {
        cache?.let { return it }
        val app = ctx.applicationContext
        val dir = File(app.cacheDir, DIR).apply { mkdirs() }
        val c = SimpleCache(
            dir,
            LeastRecentlyUsedCacheEvictor(MAX_BYTES),
            StandaloneDatabaseProvider(app),
        )
        cache = c
        return c
} catch (e: Throwable) { Robustness.log("PlayCache.get", e); throw e }
    }

    /**
     * 记录正在用的音源地址。
     *
     * 26.11.55：以前在这里立刻 removeResource(上一首)。但 ExoPlayer 会在
     * 当前首快播完时提前打开下一首的数据源，那时当前首还在读自己那份缓存；
     * 当场删掉就断流重新走网络，听感正是「切下一首要卡半天」。
     * 改成只记地址，等 [dropPrevious]（媒体项真正切换完成）再删。
     * 同一个地址重复调用（重新缓冲）不会误删正在用的那份。
     */
    fun noteUrl(url: String) {
try {
        if (url == curUrl) return
        prevUrl = curUrl
        curUrl = url
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlayCache.noteUrl", e) }
    }

    /** 26.12.34：预缓存指定要保留的音源（当前 + 下一首） */
    fun setKeep(urls: Set<String>) { keepUrls = urls }

    /** 记录某首歌解析出的真实直链，[PreCache] 用它零请求拿到当前首地址 */
    fun noteResolved(ssid: String, url: String) {
try {
        if (ssid.isNotBlank() && url.isNotBlank()) resolved[ssid] = url
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlayCache.noteResolved", e) }
    }

    fun resolvedUrl(ssid: String): String? = resolved[ssid]

    /**
     * 媒体项切换完成后收敛缓存：只删**既不是当前/上一首、也不在预缓存保留集合**
     * 里的资源。以前无条件删上一首，会把刚缓存好的下一首一起删掉。
     */
    fun dropPrevious() {
try {
        val keep = setOfNotNull(curUrl, prevUrl) + keepUrls
        prevUrl = null
        val c = cache ?: return
        runCatching {
            val removed = c.keys.toList().count { k ->
                if (k in keep) false else { c.removeResource(k); true }
            }
            if (removed > 0) NmLog.note("播放缓存收敛：清掉 $removed 个旧音源，保留 ${keep.size} 个")
        }
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlayCache.dropPrevious", e) }
    }

    /** 26.11.55：当前实际交给播放器的音源地址，投屏直接复用，不再重新解析 */
    fun current(): String? = curUrl

    @Synchronized
    fun release() {
try {
        runCatching { cache?.release() }
        cache = null
        curUrl = null
        prevUrl = null
        keepUrls = emptySet()
        resolved.clear()
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlayCache.release", e) }
    }

    /**
     * 26.12.39：边听边缓存的**中间产物**。
     *
     * [PreCache] 从 SimpleCache 把整首从头读到 EOF 时，顺手把同一份字节
     * 写到这里；[ListenSave] 拿它直接交给 LocalLib.download 打成单文件，
     * 不用重新下一次、也不用碰 media3 私有分片格式。按直链 SHA-256 确定性
     * 命名，App 重启后仍能复用。只有完整读完才 rename 成最终文件。
     *
     * 它在 cacheDir，属于可清理缓存；真正的成品在 Download/GoMusic/音乐/。
     */
    fun rawCacheFile(ctx: Context, url: String): File {
try {
        val d = File(ctx.applicationContext.cacheDir, "listenraw").apply { mkdirs() }
        val key = runCatching {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            md.digest(url.toByteArray(Charsets.UTF_8)).joinToString("") { b ->
                Integer.toHexString(b.toInt() and 0xff).padStart(2, '0')
            }
        }.getOrDefault(url.hashCode().toString())
        return File(d, "$key.bin")
} catch (e: Throwable) { Robustness.log("PlayCache.rawCacheFile", e); throw e }
    }

    /** 清空播放缓存（设置里「清除缓存」用） */
    @Synchronized
    fun clear(ctx: Context) {
try {
        val c = cache
        if (c != null) {
            runCatching {
                c.keys.toList().forEach { k -> c.removeResource(k) }
            }
        }
        runCatching { File(ctx.applicationContext.cacheDir, DIR).deleteRecursively() }
        curUrl = null
        prevUrl = null
        keepUrls = emptySet()
        resolved.clear()
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlayCache.clear", e) }
    }
}
