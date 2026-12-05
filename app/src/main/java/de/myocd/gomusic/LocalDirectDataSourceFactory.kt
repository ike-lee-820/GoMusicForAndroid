@file:OptIn(UnstableApi::class)
package de.myocd.gomusic

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * 26.12.23：本地音频（file:// / content://）**不进 SimpleCache**。
 *
 * 边播边缓存是为网络流设计的；资料库现在会扫出几百 MB 的 192kHz /
 * 32-bit float WAV，CacheDataSource 一边读一边往缓存写，大文件 seek /
 * 缓存空间不足时极易出现数据错位，听感就是持续爆裂的「炸音」。
 * 网络直链仍走原来的 CacheDataSource，离线播放能力不变。
 *
 * 26.12.38：新增 [cacheEnabled] —— 设置里「边听边缓存」关闭时，网络音源
 * 也直接走 [upstream]，不写 SimpleCache。判断放在每次 [open] 而不是
 * [createDataSource]，所以开关在切歌 / 重新缓冲时立即生效，不用重建播放器。
 */
@UnstableApi
class LocalDirectDataSourceFactory(
    private val upstream: DataSource.Factory,
    private val cached: DataSource.Factory,
    private val cacheEnabled: () -> Boolean = { true },
) : DataSource.Factory {

    override fun createDataSource(): DataSource {
        val direct = upstream.createDataSource()
        val cache = cached.createDataSource()
        return object : DataSource {
            private var cur: DataSource = cache

            override fun addTransferListener(transferListener: TransferListener) {
                direct.addTransferListener(transferListener)
                cache.addTransferListener(transferListener)
            }

            override fun open(dataSpec: DataSpec): Long {
                val scheme = dataSpec.uri.scheme
                val local = scheme.isNullOrBlank() ||
                    scheme.equals("file", true) ||
                    scheme.equals("content", true)
                // 26.12.38：本地文件永远直通；网络音源只在开关打开时走缓存。
                // 关闭时不写盘、不读盘，播完不留任何缓存片段。
                val useCache = !local && runCatching { cacheEnabled() }.getOrDefault(true)
                cur = if (useCache) cache else direct
                if (!useCache) return cur.open(dataSpec)
                // 26.12.25：SimpleCache 损坏 / 磁盘满 / 缓存目录被系统清理时，
                // CacheDataSource.open 会抛异常，导致**所有在线歌曲都播不了**。
                // 这时直接绕开缓存读网络，歌照常播（只是这次不落盘）。
                return try {
                    cur.open(dataSpec)
                } catch (e: Exception) {
                    runCatching { cache.close() }
                    cur = direct
                    direct.open(dataSpec)
                }
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                cur.read(buffer, offset, length)

            override fun getUri(): Uri? = cur.getUri()

            override fun getResponseHeaders(): Map<String, List<String>> =
                cur.getResponseHeaders()

            override fun close() {
                runCatching { cur.close() }
            }
        }
    }
}
