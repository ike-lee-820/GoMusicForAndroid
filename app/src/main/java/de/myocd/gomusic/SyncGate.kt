package de.myocd.gomusic

/**
 * 26.12.51：全量歌单同步期间的**带宽让路**标记。
 *
 * 强同步每次进 App / 回前台都跑，会连着打 /user/playlist 三路分类、
 * 每张歌单 /playlist/detail（超 1000 首再加 /playlist/track/all 分页）、
 * 补传 /playlist/tracks、排序 /song/order/update 等一批请求。若此时播放器
 * 的多连接分段（默认 6 条）和整首预缓存（再 3 条）同时全速跑，弱网下
 * 音频流就会反复 underrun —— 即「播放音乐很卡顿」。
 *
 * 这里只做**收敛**，不跳过任何同步或缓存任务：同步期间音频并发连接减半、
 * 整首预缓存最多等 20 秒再继续，同步一结束全部恢复原配置。
 * 用计数而不是布尔，是因为「排队的下一次强制同步」会在本轮 try 里起新
 * 一轮同步，外层 finally 不能提前把标记清掉。
 */
object SyncGate {
    private val active = java.util.concurrent.atomic.AtomicInteger(0)

    val syncing: Boolean get() = active.get() > 0

    fun begin() { active.incrementAndGet() }

    fun end() { active.updateAndGet { n -> (n - 1).coerceAtLeast(0) } }
}
