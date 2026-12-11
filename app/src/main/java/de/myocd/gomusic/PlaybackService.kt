package de.myocd.gomusic

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.telephony.PhoneStateListener
import android.telephony.TelephonyManager
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.IOException
import androidx.media3.exoplayer.DefaultLoadControl

/**
 * 后台播放服务。
 * 队列条目使用占位地址 gomusic:///<ssid>，加载时按当前音质解析：
 * 已下载的走本地文件，网易云歌曲走网易云取地址接口；旧曲库源站已移除，
 * 其余条目没有在线音源，直接报错。
 *
 * 后台播放策略见 [applyFocus]：可被打断 / 仅通话暂停 / 始终播放。
 */
@OptIn(UnstableApi::class)
/** 网易云 CDN 校验来源，缺 Referer 会返回 403 */
private val NM_HEADERS = mapOf(
    "Referer" to "https://music.163.com/",
    "User-Agent" to NM_UA,
)

private const val NM_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/123.0.0.0 Safari/537.36"

class PlaybackService : MediaSessionService() {
    companion object {
        /** 设置里改了后台播放策略后，用它通知服务重新应用（服务读 Prefs） */
        const val ACTION_APPLY_FOCUS = "de.myocd.gomusic.APPLY_FOCUS"
        /** 录制页进入 / 退出时，服务层直接暂停 / 恢复，兜底 MediaController 未就绪 */
        const val ACTION_REC_PAUSE = "de.myocd.gomusic.REC_PAUSE"
        const val ACTION_REC_RESUME = "de.myocd.gomusic.REC_RESUME"
    }

    private var session: MediaSession? = null
    private var player: ExoPlayer? = null

    private var callListener: PhoneStateListener? = null
    private var pausedByCall = false
    /** 用户自己点了暂停：自动切歌时不能把它又唤醒 */
    @Volatile
    private var userPaused = false

    // ---- 后台保活 ----
    private val handler = Handler(Looper.getMainLooper())
    private var wifiLock: WifiManager.WifiLock? = null
    private var connectivityManager: ConnectivityManager? = null

    /** 播放状态变化时把队列 / 进度存成快照，服务被回收重建时靠它复原 */
    private val stateListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
try {
            // CPU 唤醒锁由 ExoPlayer 的 WAKE_MODE_NETWORK 管，但 WiFi 射频
            // 在熄屏后还可能自己进省电态：边播边缓存会在缓冲中途断流。
            if (isPlaying) acquireWifiLock() else releaseWifiLock()
            savePlaybackState()
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlaybackService.onIsPlayingChanged", e) }
        }
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
try {
            // 只有「用户自己点暂停」才算数。音频焦点 / 耳机断开 / 远端
            // 造成的 playWhenReady=false 不该阻止自动续播。
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                userPaused = !playWhenReady
            }
            savePlaybackState()
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlaybackService.onPlayWhenReadyChanged", e) }
        }
        override fun onTimelineChanged(timeline: Timeline, reason: Int) { savePlaybackState() }
        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
try {
            savePlaybackState()
            // 26.11.55：媒体项真正切完了才删上一首缓存。以前在
            // ResolvingDataSource 里换地址就删，而下一首的数据源是提前打开的，
            // 会把还在读的当前首缓存删掉导致断流，切歌就卡半天。
            PlayCache.dropPrevious()
            // 上一首播完、播放器自动跳到下一首（AUTO），或单曲循环重播（REPEAT）。
            //
            // 这本来该接着出声，但音轨切换时不少 ROM 会发一次短暂的
            // AUDIOFOCUS_LOSS，ExoPlayer 开着自动音频焦点管理就把
            // playWhenReady 置回 false；新音源解析停在 IDLE 也会不出声。
            // 结果就是「歌名换了、进度归零，必须手动点播放」。
            // 这里在切歌后补一次 play，并延后一拍再兜一次，覆盖焦点
            // 事件比 transition 回调晚到的情况。用户主动暂停、来电、
            // 录制页暂停一律不补。
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
            ) {
                NmLog.note("自动切歌：安排续播（reason=$reason）")
                handler.post { ensurePlayingAfterTransition() }
                handler.postDelayed({ ensurePlayingAfterTransition() }, 800L)
            }
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlaybackService.onMediaItemTransition", e) }
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
try {
            savePlaybackState()
            // 二级兜底：队列还有下一首而播放器真的停在 ENDED 时主动推进。
            // 单曲循环由 REPEAT_MODE_ONE 自己处理，不干预。
            // 不在 listener 回调里直接改状态 —— ExoPlayer 可能在回调
            // 结束后把 playWhenReady 置回 false，post 到下一帧才稳。
            if (playbackState == Player.STATE_ENDED) {
                val cur = player
                if (cur != null && cur.repeatMode != Player.REPEAT_MODE_ONE
                    && cur.mediaItemCount > cur.currentMediaItemIndex + 1
                ) {
                    NmLog.note("播放结束：服务层自动切下一首")
                    handler.post {
                        val p = player ?: return@post
                        if (userPaused || pausedByCall) return@post
                        p.seekToNext()
                        p.prepare()
                        p.play()
                    }
                }
            }
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlaybackService.onPlaybackStateChanged", e) }
        }
    }

    /**
     * 自动切歌后的续播：只在确实没在播、且不是用户/来电/录制主动暂停时补。
     * 新音源解析失败会让播放器停在 IDLE 或带 error，顺手重新 prepare。
     */
    private fun ensurePlayingAfterTransition() {
try {
        val p = player ?: return
        if (userPaused || pausedByCall) return
        if (p.mediaItemCount == 0) return
        if (p.isPlaying && p.playWhenReady) return
        when {
            p.playerError != null -> {
                NmLog.note("自动切歌：播放器出错，重新准备后续播")
                p.prepare()
                p.play()
            }
            p.playbackState == Player.STATE_IDLE -> {
                NmLog.note("自动切歌：播放器停在 IDLE，重新准备后续播")
                p.prepare()
                p.play()
            }
            else -> {
                NmLog.note("自动切歌：playWhenReady 被关掉，补一次 play")
                p.play()
            }
        }
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlaybackService.ensurePlayingAfterTransition", e) }
    }

    /** 定期存一次进度：切歌 / 暂停等事件之间被强杀时，位置不至于差太多 */
    private val stateSaver = object : Runnable {
        override fun run() {
try {
            if ((player?.mediaItemCount ?: 0) > 0) savePlaybackState()
            handler.postDelayed(this, 15_000L)
} catch (e: Throwable) { Robustness.log("PlaybackService.run", e); throw e }
        }
    }

    /** Doze 断网又恢复后，播放器可能卡在错误 / IDLE，主动重新准备一次 */
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
try {
            handler.post { retryIfStalled() }
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlaybackService.onAvailable", e) }
        }
        override fun onLost(network: Network) {
try {
            NmLog.note("网络断开，恢复后重试播放")
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlaybackService.onLost", e) }
        }
    }

    override fun onCreate() {
try {
        super.onCreate()
        val resolver = ResolvingDataSource.Resolver { spec ->
            if (spec.uri.scheme == "gomusic") {
                val ssid = spec.uri.lastPathSegment ?: throw IOException("bad uri")
                val p = Prefs(applicationContext)
                // 已下载过的歌曲直接放本地文件，离线也能播。
                // 同一首歌可能有多个音质的下载，按当前音质挑对应的那份
                // 音质由 MediaItem 的 uri 带过来（?q=&nl=）：换音质时 uri 变了，
                // 播放器才会真正重新解析音源；只靠 prefs 的话 replaceMediaItem
                // 拿到的是同一个 uri，ExoPlayer 认为没变化，音质切了却不换音源
                val q = spec.uri.getQueryParameter("q")?.takeIf { it.isNotBlank() } ?: p.quality
                val nl = spec.uri.getQueryParameter("nl")?.takeIf { it.isNotBlank() } ?: p.nmLevel
                // 26.12.18：插入曲库歌曲切档位时也走 nl（updateQuality 写在 nl 上）
                // 26.12.45：索引解析 / 首选项读取任何异常都不许炸播放解析线程
                runCatching { InsertLib.ensure(applicationContext) }
                val wantQuality = if (
                    (neteaseIdOf(ssid) != null || InsertLib.isInsert(ssid)) && nl.isNotBlank()
                ) nl else q
                val local = runCatching {
                    LocalLib.audioUri(applicationContext, ssid, wantQuality)
                }.getOrNull()
                val ins = if (InsertLib.isInsert(ssid)) runCatching {
                    InsertLib.playUrlWithLevel(ssid, wantQuality)
                }.getOrNull() else null
                if (local != null) {
                    spec.withUri(local)
                } else if (ins != null) {
                    // 26.12.23：直链**原样使用**，不再把 http:// 强行改成 https://。
                    // playLinks 给的可能是只支持 http 的自建/CDN 源，强升 https 会
                    // 拿到 403 / 证书错误页甚至 HTML，ExoPlayer 把它当音频解就是
                    // 持续爆裂的「炸音」。Manifest 已开启 usesCleartextTraffic，
                    // http 直链可正常播放；Detector 探测用的也正是这个原地址。
                    val raw = ins.first
                    NmLog.media(raw, "插入曲库直链 档位=${ins.second}")
                    NmLog.note("解析到音源：${ins.second} -> $raw")
                    PlayCache.noteUrl(raw)
                    // 26.12.34：记下 ssid → 真实直链，整首预缓存按 ssid 直接取
                    PlayCache.noteResolved(ssid, raw)
                    spec.withUri(Uri.parse(raw))
                } else {
                    val nid = neteaseIdOf(ssid)
                    val url = try {
                        if (nid != null) {
                            // 未登录也要走网易云取地址：只是拿不到高音质档位，
                            // 但仍能播。旧曲库源站已移除，不再有任何本地在线接口兜底
                            Netease.cookie = p.nmCookie
                            Netease.audioUrl(nid, q, nl.takeIf { it.isNotBlank() })
                                ?: throw IOException("网易云没有可用音源")
                        } else {
                            // 26.11.95：旧曲库源站已彻底移除，非网易云歌没有在线音源。
                            // 已下载文件在上面已经命中；没下载就明确报错，不再碰任何旧接口。
                            throw IOException(
                                "该歌曲没有在线音源：旧曲库源站已移除，请播放本地文件或用网易云搜索"
                            )
                        }
                    } catch (e: Exception) {
                        throw IOException(e)
                    }
                    // 26.12.25：不再把 http:// 强行改成 https://。
                    // 有些部署的 CDN 只提供 http 地址，强升后拿 403 / 证书错误页，
                    // 结果就是「所有在线歌曲无法播放」。清单已开启
                    // usesCleartextTraffic，且 setAllowCrossProtocolRedirects(true)
                    // 会自动跟随 http→https 重定向，原样使用最稳。
                    val u = Uri.parse(url)
                    // 网易云 CDN 校验 Referer / UA，缺了会返回 403。
                    // 以前只在「已登录」时带，未登录用户拿到地址也全被 403 ——
                    // 这是「所有在线歌曲无法播放」的另一个根因。现在一律带。
                    NmLog.media(url, "网易云 id=$nid 音质=$q 请求头=$NM_HEADERS")
                    NmLog.note("解析到播放地址：$url（网易云 id=$nid）")
                    // 交给 CacheDataSource：边播边缓存，播完即整首落盘。
                    // 切歌或换音质时 PlayCache.noteUrl 会清掉上一份
                    PlayCache.noteUrl(url)
                    PlayCache.noteResolved(ssid, url)
                    spec.withUri(u).withRequestHeaders(NM_HEADERS)
                }
            } else spec
        }
        // 默认带上浏览器 UA：部分 CDN 会拒绝 ExoPlayer 默认的 UA
        val httpBase = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(mapOf("User-Agent" to NM_UA))
            // 默认超时偏长，网络差时会干等很久才有反应
            .setConnectTimeoutMs(8_000)
            .setReadTimeoutMs(8_000)
        // 26.12.43：音频直链不再单连接顺序读 —— 按 2MiB 分段、N 条连接并发拉。
        // 探测不支持 Range / 小文件 / seek 会自动退回上面的单连接实现。
        val http = ParallelHttpDataSource.Factory(
            httpBase, cacheDir,
            { Prefs(this).audioThreads },
            NM_HEADERS,
        )
        // 用 DefaultDataSource 包一层，才能播放本地 content:// / file:// 的音频
        val upstream = DefaultDataSource.Factory(this, http)
        // 边播边缓存：播放器一边读，数据一边写进 SimpleCache，
        // 不用先把整首下完才开始播（那样每首都要干等）
        val cached = CacheDataSource.Factory()
            .setCache(PlayCache.get(this))
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        // 26.12.23：本地 file/content 音源直接读，不经过 SimpleCache
        // 26.12.39：播放内部 SimpleCache 保持常开（只用于播放加速），
        // 「边听边缓存」开关管的是另存到下载目录，不在这里判定。
        val dsFactory = ResolvingDataSource.Factory(
            LocalDirectDataSourceFactory(upstream, cached), resolver,
        )

        // 加大缓冲：默认的缓冲量偏小，网络一抖就容易停下来转圈。
        // prioritizeTimeOverSizeThresholds 让它优先凑够时间长度而不是数据量，
        // 弱网下也能尽快开始播放并持续缓冲
        val loadControl = DefaultLoadControl.Builder()
            // 26.12.21：24/32-bit 直出后不再做任何重采样，高码率源更要防
            // underrun。12.3 Mbps 的 192kHz/32-bit float PCM 每秒约 1.5MB，
            // 旧配置的 targetBufferBytes 由带宽估计推算（初始常只有 1~2Mbps），
            // 60s 缓冲只给十几 MB → 反复断流、听起来像炸音。
            // 固定 96MiB（约 66s @12.3Mbps），并放宽时间阈值与起播缓冲。
            .setBufferDurationsMs(20_000, 90_000, 5_000, 10_000)
            .setTargetBufferBytes(96 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(true)
            .setBackBuffer(60_000, false)
            .build()

        // FFmpeg 解码内核：解码器由 RenderersFactory 提供，控制面仍是原来
        // 那套 ExoPlayer，所以切内核不会丢通知 / 锁屏 / 队列 / 进度。
        // 均衡器挂在解码后的 PCM 链路上（见 EqAudioProcessor）。
        val eqProcessor = EqAudioProcessor()
        EqBridge.attach(eqProcessor)
        val initialPrefs = Prefs(applicationContext)
        EqBridge.apply(initialPrefs.eqConfig)
        // 3D 环绕是独立链路，不使用均衡器增益
        val surroundProcessor = SurroundAudioProcessor()
        SurroundBridge.attach(surroundProcessor)
        SurroundBridge.apply(initialPrefs.surroundOn, initialPrefs.surroundStrength)
        val renderers = buildKernelRenderersFactory(this, eqProcessor, surroundProcessor)
        val builder = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(dsFactory))
            .setLoadControl(loadControl)
            .setAudioAttributes(buildAttrs(), true)
            .setHandleAudioBecomingNoisy(true)
            // 唤醒锁：熄屏几分钟后系统会让 CPU 休眠，正在播放的歌会停住、
            // 通知也跟着消失（服务被回收）。交给 ExoPlayer 在播放期间持有，
            // 暂停/播完自动释放，不会白耗电。
            // 用 WAKE_MODE_NETWORK：我们是边播边缓存，缓冲时要能继续联网。
            .setWakeMode(C.WAKE_MODE_NETWORK)
        // 26.12.22：高位深音频不走 offload DSP（192kHz/32float 必炸）
        disableAudioOffload(builder, renderers)
        val p = builder.build()
        player = p

        // 点通知回应用（media3 默认只带 launcher intent，部分 ROM 会跳到空白页）
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        p.addListener(stateListener)
        session = MediaSession.Builder(this, p)
            .setCallback(Cb())
            .setSessionActivity(openApp)
            .build()
        applyFocus()
        // 服务若是被系统回收后重建的，新 player 队列是空的 —— 通知会直接消失。
        // 从快照恢复队列（保持暂停），让前台通知和播放栏都回来。
        restoreQueue(p)
        // 监听网络恢复 + 定期存进度
        runCatching {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            connectivityManager = cm
            cm?.registerDefaultNetworkCallback(networkCallback, handler)
        }
        handler.postDelayed(stateSaver, 15_000L)
} catch (e: Throwable) { Robustness.log("PlaybackService.onCreate", e); throw e }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
try {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_APPLY_FOCUS -> applyFocus()
            ACTION_REC_PAUSE -> {
                userPaused = true
                runCatching { player?.pause() }
                NmLog.note("录制页：服务层暂停播放")
            }
            ACTION_REC_RESUME -> {
                userPaused = false
                runCatching { player?.play() }
                NmLog.note("录制页：服务层恢复播放")
            }
        }
        // 被系统回收后让系统重建服务：onCreate 会从队列快照复原，
        // 否则进程一没，前台通知也随之消失
        return START_STICKY
} catch (e: Throwable) { Robustness.log("PlaybackService.onStartCommand", e); throw e }
    }

    /** 划掉最近任务时，正在播放就别跟着停（国产 ROM 特别喜欢连服务一起收） */
    override fun onTaskRemoved(rootIntent: Intent?) {
try {
        val p = player
        if (p != null && p.mediaItemCount > 0 && (p.isPlaying || p.playWhenReady)) {
            NmLog.note("任务卡片被划掉：保持前台播放服务")
            return
        }
        super.onTaskRemoved(rootIntent)
} catch (e: Throwable) { Robustness.log("PlaybackService.onTaskRemoved", e); throw e }
    }

    // -------------------------------------------------------------------
    // 后台保活：WiFi 锁 / 网络恢复重连 / 队列快照
    // -------------------------------------------------------------------
    @Suppress("DEPRECATION")
    private fun acquireWifiLock() {
try {
        runCatching {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                wifiLock = wm?.createWifiLock(
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF, "GoMusic:playback",
                )
            }
            wifiLock?.let { if (!it.isHeld) it.acquire() }
        }
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlaybackService.acquireWifiLock", e) }
    }

    private fun releaseWifiLock() {
try {
        runCatching { wifiLock?.let { if (it.isHeld) it.release() } }
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlaybackService.releaseWifiLock", e) }
    }

    /** 网络回来后，播放器若停在错误 / IDLE，重新准备一次 */
    private fun retryIfStalled() {
try {
        val p = player ?: return
        if (p.mediaItemCount == 0) return
        runCatching {
            when {
                p.playerError != null -> {
                    NmLog.note("网络恢复：播放器出错，重新准备")
                    p.prepare()
                }
                p.playbackState == Player.STATE_IDLE -> {
                    NmLog.note("网络恢复：重新准备播放器")
                    p.prepare()
                }
                // STATE_BUFFERING 时 ExoPlayer 自己会重试，不额外干预
                else -> Unit
            }
        }
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlaybackService.retryIfStalled", e) }
    }

    /** 把当前队列与进度写成快照，服务重建时读回来 */
    private fun savePlaybackState() {
try {
        val p = player ?: return
        runCatching {
            val arr = JsonArray((0 until p.mediaItemCount).map { i ->
                val m = p.getMediaItemAt(i)
                val meta = m.mediaMetadata
                JsonObject(
                    mapOf(
                        "s" to JsonPrimitive(m.mediaId),
                        "u" to JsonPrimitive(m.localConfiguration?.uri?.toString() ?: ""),
                        "t" to JsonPrimitive(meta.title?.toString() ?: ""),
                        "a" to JsonPrimitive(meta.artist?.toString() ?: ""),
                        "c" to JsonPrimitive(meta.artworkUri?.toString() ?: ""),
                    ),
                )
            })
            val pr = Prefs(applicationContext)
            pr.lastQueue = arr.toString()
            pr.lastQueueIndex = p.currentMediaItemIndex.coerceAtLeast(0)
            pr.lastQueuePos = p.currentPosition.coerceAtLeast(0L)
        }
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlaybackService.savePlaybackState", e) }
    }

    /** 服务重建后复原队列：只放回去，不自动出声，用户点播放继续 */
    private fun restoreQueue(p: ExoPlayer) {
try {
        val pr = Prefs(applicationContext)
        val raw = pr.lastQueue
        if (raw.isBlank()) return
        val arr = runCatching { Http.json.parseToJsonElement(raw) as? JsonArray }.getOrNull()
            ?: return
        val items = arr.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = (o["s"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val uri = (o["u"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
                ?: "gomusic:///$id"
            val title = (o["t"] as? JsonPrimitive)?.content.orEmpty()
            val artist = (o["a"] as? JsonPrimitive)?.content.orEmpty()
            val cover = (o["c"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
            MediaItem.Builder()
                .setMediaId(id)
                .setUri(uri)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(title)
                        .setArtist(artist)
                        .setArtworkUri(cover?.let { runCatching { Uri.parse(it) }.getOrNull() })
                        .build(),
                )
                .build()
        }
        if (items.isEmpty()) return
        val idx = pr.lastQueueIndex.coerceIn(0, items.lastIndex)
        val pos = pr.lastQueuePos.coerceAtLeast(0L)
        p.setMediaItems(items, idx, pos)
        p.playWhenReady = false
        savePlaybackState()
        NmLog.note("服务重建：已恢复队列 ${items.size} 首，停在 ${pos}ms")
} catch (e: Throwable) { Robustness.log("PlaybackService.restoreQueue", e); throw e }
    }

    private fun buildAttrs(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()

    /**
     * 应用后台播放策略：
     * - [FOCUS_NORMAL]：交给系统音频焦点，其他应用播放/通话都会暂停本应用
     * - [FOCUS_CALL_ONLY]：不让播放器管理焦点（其他应用播放不会打断），只在通话时暂停，挂断后继续
     * - [FOCUS_ALWAYS]：完全不处理焦点，强行播放
     */
    private fun applyFocus() {
try {
        val p = player ?: return
        val mode = Prefs(this).playFocus
        p.setAudioAttributes(buildAttrs(), mode == FOCUS_NORMAL)
        if (mode == FOCUS_CALL_ONLY) startCallWatch() else stopCallWatch()
} catch (e: Throwable) { Robustness.log("PlaybackService.applyFocus", e); throw e }
    }

    @Suppress("DEPRECATION")
    private fun startCallWatch() {
try {
        if (callListener != null) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE)
            != PackageManager.PERMISSION_GRANTED
        ) return
        val tm = runCatching { getSystemService(TELEPHONY_SERVICE) as TelephonyManager }.getOrNull()
            ?: return
        val l = object : PhoneStateListener() {
            override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                val p = player ?: return
                when (state) {
                    TelephonyManager.CALL_STATE_IDLE -> {
                        if (pausedByCall) {
                            pausedByCall = false
                            p.play()
                        }
                    }
                    TelephonyManager.CALL_STATE_RINGING, TelephonyManager.CALL_STATE_OFFHOOK -> {
                        if (p.playWhenReady && p.playbackState != androidx.media3.common.Player.STATE_IDLE) {
                            pausedByCall = true
                            p.pause()
                        }
                    }
                }
            }
        }
        runCatching { tm.listen(l, PhoneStateListener.LISTEN_CALL_STATE) }
        callListener = l
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlaybackService.startCallWatch", e) }
    }

    @Suppress("DEPRECATION")
    private fun stopCallWatch() {
try {
        val l = callListener ?: return
        callListener = null
        pausedByCall = false
        runCatching {
            val tm = getSystemService(TELEPHONY_SERVICE) as TelephonyManager
            tm.listen(l, PhoneStateListener.LISTEN_NONE)
        }
} catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; Robustness.log("PlaybackService.stopCallWatch", e) }
    }

    private class Cb : MediaSession.Callback {
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> {
            val out = mediaItems.map {
                it.buildUpon()
                    .setUri(it.localConfiguration?.uri ?: Uri.parse("gomusic:///${it.mediaId}"))
                    .build()
            }.toMutableList()
            return Futures.immediateFuture(out)
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
try {
        stopCallWatch()
        handler.removeCallbacks(stateSaver)
        runCatching { connectivityManager?.unregisterNetworkCallback(networkCallback) }
        releaseWifiLock()
        player?.let {
            runCatching { savePlaybackState() }
            it.removeListener(stateListener)
        }
        // 释放 SimpleCache（边播边缓存用的）
        runCatching { PreCache.cancel() }
        runCatching { ListenSave.cancel() }
        runCatching { PlayCache.release() }
        session?.run {
            player.release()
            release()
        }
        session = null
        player = null
        super.onDestroy()
} catch (e: Throwable) { Robustness.log("PlaybackService.onDestroy", e); throw e }
    }
}
