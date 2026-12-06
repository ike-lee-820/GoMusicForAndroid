@file:OptIn(UnstableApi::class)
package de.myocd.gomusic

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 26.12.43：音频直链的**多连接并发分段读取**。
 *
 * 取地址接口早就有并发（OkHttp Dispatcher），但音频流本身一直走
 * `DefaultHttpDataSource` 的**单条 HTTP 连接顺序读** —— 服务端/CDN 对单连接
 * 限速时，地址拿到了、缓冲却慢慢爬，就是「加载很慢」。提高 API 的线程数
 * 对这条流一点用都没有。
 *
 * 这里在 DataSource 层把一首歌切成 2MiB 一段，用 N 条独立连接同时拉
 * （`Range: bytes=start-end`），按绝对位置写进临时文件；播放器的 read
 * 仍按顺序消费，哪段没到就只等那一段，不阻塞整条流。
 *
 * 降级是硬要求，任何一步不对都回到原来的单连接 `DefaultHttpDataSource`：
 *  - 非 http/https、seek（position != 0 / 指定了 length）、线程数 < 2；
 *  - 探测请求不是 206、拿不到 Content-Range、文件太小；
 *  - 某段重试后仍失败 → 从当前位置开一条带 Range 的单连接续读，
 *    已播出的字节不会错位，也不会中断播放。
 */
class ParallelHttpDataSource(
    private val baseFactory: DefaultHttpDataSource.Factory,
    private val cacheDir: File,
    private val threads: Int,
    private val defaultHeaders: Map<String, String>,
) : DataSource {

    class Factory(
        private val baseFactory: DefaultHttpDataSource.Factory,
        private val cacheDir: File,
        private val threads: () -> Int,
        private val defaultHeaders: Map<String, String>,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            ParallelHttpDataSource(baseFactory, cacheDir, threads(), defaultHeaders)
    }

    companion object {
        /** 小于这个体积不值得开多条连接（探测的 1 RTT 比省下的时间还多） */
        private const val MIN_PARALLEL_BYTES = 512L * 1024L
        private const val CHUNK = 2L * 1024L * 1024L
        private const val MAX_SEGMENTS = 512
        private const val SEG_WAIT_MS = 20_000L
        private const val BUF_SIZE = 64 * 1024

        /** 设置里可选的连接数；默认 6，弱网/单连接限速明显时可调到 8/12 */
        val THREAD_CHOICES = listOf(4, 6, 8, 12)
        const val DEFAULT_THREADS = 6

        /** 音频专用客户端：与接口请求完全隔离，互不抢线程池/连接池 */
        private val client: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .callTimeout(0, TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(true)
                .dispatcher(Dispatcher().apply {
                    maxRequests = 128
                    maxRequestsPerHost = 64
                })
                .connectionPool(ConnectionPool(24, 5, TimeUnit.MINUTES))
                .build()
        }
    }

    private class Seg {
        val done = CountDownLatch(1)
        @Volatile var ok = false
    }

    private val listeners = CopyOnWriteArrayList<TransferListener>()
    private val activeCalls = ConcurrentLinkedQueue<Call>()
    private val nextIndex = AtomicInteger(0)
    private val errorRef = AtomicReference<IOException?>(null)

    @Volatile private var closed = false
    private var dataSpec: DataSpec? = null
    private var url: String = ""
    private var reqHeaders: Headers = Headers.Builder().build()
    private var total = 0L
    private var position = 0L
    private var segments: Array<Seg> = emptyArray()
    private var channel: FileChannel? = null
    private var tmpFile: File? = null
    private var executor: ExecutorService? = null
    private var parallel = false

    /** 原单连接实现：降级时用它，行为与 26.12.42 之前完全一致 */
    private var delegate: DefaultHttpDataSource? = null
    /** 并行中途失败后，从当前位置续读的单连接 */
    private var fallback: DefaultHttpDataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        listeners.add(transferListener)
    }

    override fun open(spec: DataSpec): Long {
        close()
        closed = false
        dataSpec = spec
        position = spec.position
        url = spec.uri.toString()
        reqHeaders = buildHeaders(spec.httpRequestHeaders)
        val scheme = spec.uri.scheme?.lowercase()
        val eligible = (scheme == "http" || scheme == "https") &&
            spec.position == 0L &&
            spec.length == C.LENGTH_UNSET.toLong() &&
            threads >= 2
        if (!eligible) return openDelegate(spec)

        val size = probe(url, reqHeaders)
        if (size == null || size < MIN_PARALLEL_BYTES) return openDelegate(spec)
        total = size

        val count = ((size + CHUNK - 1) / CHUNK).toInt()
            .coerceAtLeast(1).coerceAtMost(MAX_SEGMENTS)
        val dir = File(cacheDir, "parallel").apply { mkdirs() }
        val f = File(dir, "p${(url.hashCode().toLong() and 0x7fffffffL)}_${System.nanoTime()}.tmp")
        val ch = try {
            RandomAccessFile(f, "rw").channel
        } catch (e: Exception) {
            f.delete()
            return openDelegate(spec)
        }
        channel = ch
        tmpFile = f
        segments = Array(count) { Seg() }
        parallel = true
        val n = threads.coerceAtMost(count)
        val ex = Executors.newFixedThreadPool(n)
        executor = ex
        repeat(n) { ex.execute { worker(count) } }
        NmLog.note("音频并发：${n} 线程 / ${count} 段 / ${size / 1024 / 1024}MB $url")
        fireStart(spec)
        return size
    }

    private fun buildHeaders(specHeaders: Map<String, String>): Headers {
        val b = Headers.Builder()
        for ((k, v) in defaultHeaders) b.add(k, v)
        for ((k, v) in specHeaders) {
            if (!defaultHeaders.keys.any { it.equals(k, true) }) b.add(k, v)
        }
        return b.build()
    }

    private fun probe(u: String, h: Headers): Long? {
        val req = Request.Builder().url(u).headers(h)
            .header("Range", "bytes=0-0").get().build()
        return try {
            client.newCall(req).execute().use { r ->
                if (r.code != 206) null
                else {
                    val cr = r.header("Content-Range") ?: return@use null
                    cr.substringAfterLast('/').trim().toLongOrNull()
                        ?.takeIf { it > 0 }
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun worker(count: Int) {
        val ch = channel ?: return
        while (!closed) {
            val i = nextIndex.getAndIncrement()
            if (i >= count) break
            val start = i.toLong() * CHUNK
            val end = minOf(total - 1, (i.toLong() + 1) * CHUNK - 1)
            var ok = false
            for (attempt in 0..1) {
                if (closed) break
                val req = Request.Builder().url(url).headers(reqHeaders)
                    .header("Range", "bytes=$start-$end").get().build()
                val call = client.newCall(req)
                activeCalls.add(call)
                try {
                    call.execute().use { r ->
                        if (r.code == 206) {
                            val body = r.body
                            if (body != null) {
                                val buf = ByteArray(BUF_SIZE)
                                var pos = start
                                body.byteStream().use { input ->
                                    while (pos <= end && !closed) {
                                        val want = minOf(buf.size.toLong(), end - pos + 1).toInt()
                                        val n = input.read(buf, 0, want)
                                        if (n < 0) break
                                        if (n > 0) {
                                            var w = 0
                                            while (w < n) {
                                                val k = ch.write(
                                                    ByteBuffer.wrap(buf, w, n - w), pos + w,
                                                )
                                                if (k <= 0) break
                                                w += k
                                            }
                                            if (w < n) { pos += w; break }
                                            pos += n
                                        }
                                    }
                                }
                                ok = pos > end
                            }
                        }
                    }
                } catch (e: Exception) {
                    // 换一次连接重试；仍失败由 read 侧降级到单连接续读
                } finally {
                    activeCalls.remove(call)
                }
                if (ok) break
            }
            val seg = segments[i]
            seg.ok = ok
            seg.done.countDown()
            if (!ok) errorRef.compareAndSet(null, IOException("并发分段失败 bytes=$start-$end"))
        }
    }

    override fun read(buffer: ByteArray, offset: Int, readLength: Int): Int {
        if (readLength == 0) return 0
        val fb = fallback
        if (fb != null) return readFallback(fb, buffer, offset, readLength)
        if (!parallel) {
            val d = delegate ?: return C.RESULT_END_OF_INPUT
            return readFallback(d, buffer, offset, readLength)
        }
        if (position >= total) return C.RESULT_END_OF_INPUT
        val idx = (position / CHUNK).toInt()
        if (idx >= segments.size) return C.RESULT_END_OF_INPUT
        val seg = segments[idx]
        if (!seg.done.await(SEG_WAIT_MS, TimeUnit.MILLISECONDS) || !seg.ok) {
            if (!startFallback()) throw errorRef.get() ?: IOException("音频并发分段失败")
            return readFallback(fallback!!, buffer, offset, readLength)
        }
        val segEnd = minOf(total, (idx.toLong() + 1) * CHUNK)
        val want = minOf(readLength.toLong(), segEnd - position, total - position)
            .coerceAtLeast(1L).toInt()
        val ch = channel ?: return C.RESULT_END_OF_INPUT
        val bb = ByteBuffer.wrap(buffer, offset, want)
        var got = 0
        try {
            while (got < want) {
                val n = ch.read(bb, position + got)
                if (n < 0) break
                if (n == 0) break
                got += n
            }
        } catch (e: Exception) {
            got = 0
        }
        if (got <= 0) {
            if (!startFallback()) throw errorRef.get() ?: IOException("音频分段读取失败")
            return readFallback(fallback!!, buffer, offset, readLength)
        }
        position += got
        fireBytes(got)
        return got
    }

    private fun readFallback(
        d: DefaultHttpDataSource, buffer: ByteArray, offset: Int, readLength: Int,
    ): Int {
        val n = d.read(buffer, offset, readLength)
        if (n > 0) {
            position += n
            fireBytes(n)
        }
        return n
    }

    /** 某段失败：从当前绝对位置开一条带 Range 的单连接，字节顺序严格衔接 */
    private fun startFallback(): Boolean {
        if (fallback != null) return true
        val spec = dataSpec ?: return false
        val d = try {
            baseFactory.createDataSource().also { n ->
                val sub = DataSpec.Builder()
                    .setUri(spec.uri)
                    .setHttpRequestHeaders(spec.httpRequestHeaders)
                    .setPosition(position)
                    .setLength(C.LENGTH_UNSET.toLong())
                    .setFlags(spec.flags)
                    .build()
                n.open(sub)
            }
        } catch (e: Exception) {
            errorRef.compareAndSet(null, IOException(e))
            return false
        }
        fallback = d
        NmLog.note("音频并发降级：从 ${position} 字节起单连接续读")
        return true
    }

    private fun openDelegate(spec: DataSpec): Long {
        val d = baseFactory.createDataSource()
        delegate = d
        val n = d.open(spec)
        fireStart(spec)
        return n
    }

    private fun fireStart(spec: DataSpec) {
        for (l in listeners) {
            runCatching {
                l.onTransferInitializing(this, spec, true)
                l.onTransferStart(this, spec, true)
            }
        }
    }

    private fun fireBytes(n: Int) {
        val spec = dataSpec ?: return
        for (l in listeners) runCatching { l.onBytesTransferred(this, spec, true, n) }
    }

    override fun getUri(): Uri? = dataSpec?.uri ?: delegate?.uri ?: fallback?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        (fallback ?: delegate)?.responseHeaders ?: emptyMap()

    override fun close() {
        if (closed && !parallel && delegate == null && fallback == null) return
        closed = true
        for (c in activeCalls) runCatching { c.cancel() }
        activeCalls.clear()
        runCatching { executor?.shutdownNow() }
        executor = null
        for (s in segments) runCatching { s.done.countDown() }
        runCatching { channel?.close() }
        channel = null
        tmpFile?.let { runCatching { it.delete() } }
        tmpFile = null
        runCatching { fallback?.close() }
        fallback = null
        runCatching { delegate?.close() }
        delegate = null
        val spec = dataSpec
        if (spec != null) {
            for (l in listeners) runCatching { l.onTransferEnd(this, spec, true) }
        }
        parallel = false
        segments = emptyArray()
        nextIndex.set(0)
        errorRef.set(null)
    }
}
