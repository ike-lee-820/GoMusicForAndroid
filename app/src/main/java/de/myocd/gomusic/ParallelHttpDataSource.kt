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
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicReference

/**
 * 26.12.43：音频直链的**多连接并发分段读取**。
 * 26.12.44：修复「没有缓存完毕就不能播放」。
 *
 * 26.12.43 的 `read()` 等的是**整段 2 MiB** 的 latch，播放器第一批数据
 * 必须等第一段整段下完才拿得到；再叠上同步探测请求的长超时（8s connect /
 * 25s read），起播就被硬生生拖成「缓存跑完才出声」。
 *
 * 现在把等待单位细化到 **64 KiB 片**：HTTP 请求仍按 2 MiB 段并发，但
 * worker 每写满一片就立刻放行，播放器的 read 只等当前位置所在的那一片。
 * 起播最多等 64 KiB，不等整段、更不等整首；段乱序完成也不影响字节顺序。
 *
 * 降级仍是硬要求，任何一步不对都回到原单连接 `DefaultHttpDataSource`：
 *  - 非 http/https、seek（position != 0 / 指定了 length）、线程数 < 2；
 *  - 探测请求不是 206 / 拿不到 Content-Range / 探测超时 / 文件太小；
 *  - 某片失败或等待超时 → 从当前绝对位置开一条带 Range 的单连接续读，
 *    已播出的字节严格衔接，播放不中断。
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
            ParallelHttpDataSource(baseFactory, cacheDir, effectiveThreads(threads()), defaultHeaders)
    }

    companion object {
        /** 小于这个体积不值得开多条连接（探测的 1 RTT 比省下的时间还多） */
        private const val MIN_PARALLEL_BYTES = 512L * 1024L
        /** HTTP Range 请求单位；段边界与片边界严格对齐 */
        private const val CHUNK = 2L * 1024L * 1024L
        /** 26.12.44：播放器 read 的等待单位，起播只等 64 KiB */
        private const val SLICE = 64L * 1024L
        private const val MAX_SEGMENTS = 512
        /** 26.12.45：片数组硬上限，杜绝畸形 Content-Length 直接 OOM */
        private const val MAX_SLICES = 16_384
        /** 超过这个体积直接退回单连接：段数封顶 512，声明长度不能大于实际下载范围 */
        private const val MAX_PARALLEL_BYTES = 1024L * 1024L * 1024L
        private const val SLICE_WAIT_MS = 12_000L
        private const val BUF_SIZE = 64 * 1024

        /** 0=未到 / 1=已就绪 / 2=失败（失败要让 read 立刻降级，不能干等） */
        private const val PENDING = 0
        private const val READY = 1
        private const val FAILED = 2

        /** 设置里可选的连接数；默认 6，弱网/单连接限速明显时可调到 8/12 */
        val THREAD_CHOICES = listOf(4, 6, 8, 12)
        const val DEFAULT_THREADS = 6

        /** 26.12.51：同步期间音频并发连接减半（最低 2），同步结束自动恢复 */
        fun effectiveThreads(n: Int): Int =
            if (SyncGate.syncing) (n / 2).coerceAtLeast(2) else n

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

        /**
         * 26.12.44：探测专用短超时客户端。
         * 探测是同步跑在播放器加载线程上的，用数据流的 25s read 会让起播
         * 白等一整个 RTT；探测慢/拿不到 206 就立刻退回单连接，绝不拖起播。
         */
        private val probeClient: OkHttpClient by lazy {
            client.newBuilder()
                .connectTimeout(3, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .callTimeout(5, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .build()
        }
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
    private var segmentCount = 0
    /** 每片一个 latch；read 只等当前片，不等整段 */
    private var sliceLatches: Array<CountDownLatch> = emptyArray()
    private var sliceState = AtomicIntegerArray(0)
    private var channel: FileChannel? = null
    private var tmpFile: File? = null
    private var executor: ExecutorService? = null
    private var parallel = false

    /** 原单连接实现：降级时用它，行为与 26.12.42 之前完全一致 */
    private var delegate: DefaultHttpDataSource? = null
    /** 并行中途失败后，从当前位置续读的单连接 */
    private var fallback: DefaultHttpDataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
try {
        listeners.add(transferListener)
} catch (e: Throwable) { Robustness.log("ParallelHttpDataSource.addTransferListener", e); throw e }
    }

    override fun open(spec: DataSpec): Long {
try {
        close()
        closed = false
        dataSpec = spec
        position = spec.position
        url = spec.uri.toString()
        // 26.12.45：header 名/值异常也不许炸 open，退回空头由 CDN 自行处理
        reqHeaders = runCatching { buildHeaders(spec.httpRequestHeaders) }
            .getOrDefault(Headers.Builder().build())
        val scheme = spec.uri.scheme?.lowercase()
        val eligible = (scheme == "http" || scheme == "https") &&
            spec.position == 0L &&
            spec.length == C.LENGTH_UNSET.toLong() &&
            threads >= 2
        if (!eligible) return openDelegate(spec)

        val size = probe(url, reqHeaders)
        // 26.12.45：畸形 / 超大 Content-Length 会让 Array(sliceTotal) 直接 OOM
        // 或 NegativeArraySizeException；超限一律退回单连接，绝不硬开数组。
        if (size == null || size < MIN_PARALLEL_BYTES || size > MAX_PARALLEL_BYTES)
            return openDelegate(spec)
        total = size

        segmentCount = ((size + CHUNK - 1) / CHUNK).toInt()
            .coerceAtLeast(1).coerceAtMost(MAX_SEGMENTS)
        val sliceTotal = ((size + SLICE - 1) / SLICE).toInt()
            .coerceAtLeast(1).coerceAtMost(MAX_SLICES)
        // 26.12.45：整个并行准备过程任何异常（建数组 / 建临时文件 / 起线程池）
        // 都不能炸播放器，清干净后一律退回原来的单连接实现。
        return try {
            val latches = Array(sliceTotal) { CountDownLatch(1) }
            val states = AtomicIntegerArray(sliceTotal)
            val dir = File(cacheDir, "parallel").apply { mkdirs() }
            val f = File(dir, "p${(url.hashCode().toLong() and 0x7fffffffL)}_${System.nanoTime()}.tmp")
            val ch = RandomAccessFile(f, "rw").channel
            sliceLatches = latches
            sliceState = states
            channel = ch
            tmpFile = f
            parallel = true
            val n = threads.coerceAtMost(segmentCount).coerceAtLeast(1)
            val ex = Executors.newFixedThreadPool(n)
            executor = ex
            repeat(n) { ex.execute { worker(segmentCount) } }
            NmLog.note("音频并发：${n} 线程 / ${segmentCount} 段 / ${sliceTotal} 片 / ${size / 1024 / 1024}MB $url")
            fireStart(spec)
            size
        } catch (e: Throwable) {
            NmLog.note("音频并发准备失败，退回单连接：${e.javaClass.simpleName}")
            resetParallel()
            openDelegate(spec)
        }
} catch (e: Throwable) { Robustness.log("ParallelHttpDataSource.open", e); throw e }
    }

    private fun buildHeaders(specHeaders: Map<String, String>): Headers {
try {
        val b = Headers.Builder()
        for ((k, v) in defaultHeaders) b.add(k, v)
        for ((k, v) in specHeaders) {
            if (!defaultHeaders.keys.any { it.equals(k, true) }) b.add(k, v)
        }
        return b.build()
} catch (e: Throwable) { Robustness.log("ParallelHttpDataSource.buildHeaders", e); throw e }
    }

    private fun probe(u: String, h: Headers): Long? {
try {
        val req = Request.Builder().url(u).headers(h)
            .header("Range", "bytes=0-0").get().build()
        return try {
            probeClient.newCall(req).execute().use { r ->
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
} catch (e: Throwable) { Robustness.log("ParallelHttpDataSource.probe", e); throw e }
    }

    /** 标记一片就绪/失败并唤醒等待它的 read（幂等） */
    private fun markSlice(i: Int, state: Int) {
try {
        // 26.12.45：取局部快照，close() 换数组时不会越界 / 空指针
        val states = sliceState
        val latches = sliceLatches
        if (i < 0 || i >= states.length() || i >= latches.size) return
        if (states.compareAndSet(i, PENDING, state)) {
            latches[i].countDown()
        }
        // 已放行的片不再回退：后续字节由单连接续读负责
} catch (e: Throwable) { Robustness.log("ParallelHttpDataSource.markSlice", e); throw e }
    }

    /** 把 [from, to) 区间的片标记就绪（按字节绝对位置） */
    private fun markReadyRange(from: Long, to: Long) {
try {
        if (to <= from) return
        val a = (from / SLICE).toInt()
        val b = ((to - 1) / SLICE).toInt()
        for (i in a..b) markSlice(i, READY)
} catch (e: Throwable) { Robustness.log("ParallelHttpDataSource.markReadyRange", e); throw e }
    }

    private fun worker(count: Int) {
try {
        val ch = channel ?: return
        while (!closed) {
            val i = nextIndex.getAndIncrement()
            if (i >= count) break
            val start = i.toLong() * CHUNK
            val end = minOf(total - 1, (i.toLong() + 1) * CHUNK - 1)
            var ok = false
            for (attempt in 0..1) {
                if (closed) break
                // 26.12.44：每次重试都从段起点重写，避免接着上次的 pos
                // 把同一段字节错位写到后面去
                var pos = start
                var markedTo = start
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
                                            // 26.12.44：写满一片就立刻放行，
                                            // 起播不必等整段 2 MiB 下完
                                            val boundary = (pos / SLICE) * SLICE
                                            if (boundary > markedTo) {
                                                markReadyRange(markedTo, boundary)
                                                markedTo = boundary
                                            }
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
                if (ok) {
                    // 段读完：末尾不足一片的部分也放行
                    markReadyRange(markedTo, end + 1)
                    break
                }
            }
            if (!ok) {
                // 该段剩余片全部标失败，等在这些片上的 read 立刻降级
                val first = (start / SLICE).toInt()
                val last = (end / SLICE).toInt()
                for (k in first..last) markSlice(k, FAILED)
                errorRef.compareAndSet(null, IOException("并发分段失败 bytes=$start-$end"))
            }
        }
} catch (e: Throwable) { Robustness.log("ParallelHttpDataSource.worker", e); throw e }
    }

    override fun read(buffer: ByteArray, offset: Int, readLength: Int): Int {
try {
        if (readLength == 0) return 0
        // 26.12.45：close() 之后一律结束，杜绝切歌竞态下的数组越界闪退
        if (closed) return C.RESULT_END_OF_INPUT
        val fb = fallback
        if (fb != null) return readFallback(fb, buffer, offset, readLength)
        if (!parallel) {
            val d = delegate ?: return C.RESULT_END_OF_INPUT
            return readFallback(d, buffer, offset, readLength)
        }
        if (position >= total) return C.RESULT_END_OF_INPUT
        // 26.12.45：全程用局部快照，close() 替换字段不影响本次读取
        val latches = sliceLatches
        val states = sliceState
        val idx = (position / SLICE).toInt()
        if (idx >= latches.size || idx >= states.length()) return C.RESULT_END_OF_INPUT
        if (!latches[idx].await(SLICE_WAIT_MS, TimeUnit.MILLISECONDS) ||
            states.get(idx) == FAILED
        ) {
            if (!startFallback()) throw errorRef.get() ?: IOException("音频并发分片失败")
            return readFallback(fallback!!, buffer, offset, readLength)
        }
        val sliceEnd = minOf(total, (idx.toLong() + 1) * SLICE)
        val want = minOf(readLength.toLong(), sliceEnd - position, total - position)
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
            if (!startFallback()) throw errorRef.get() ?: IOException("音频分片读取失败")
            return readFallback(fallback!!, buffer, offset, readLength)
        }
        position += got
        fireBytes(got)
        return got
} catch (e: Throwable) { Robustness.log("ParallelHttpDataSource.read", e); throw e }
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

    /** 某片失败：从当前绝对位置开一条带 Range 的单连接，字节顺序严格衔接 */
    private fun startFallback(): Boolean {
try {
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
} catch (e: Throwable) { Robustness.log("ParallelHttpDataSource.startFallback", e); throw e }
    }

    private fun openDelegate(spec: DataSpec): Long {
try {
        val d = baseFactory.createDataSource()
        delegate = d
        val n = d.open(spec)
        fireStart(spec)
        return n
} catch (e: Throwable) { Robustness.log("ParallelHttpDataSource.openDelegate", e); throw e }
    }

    private fun fireStart(spec: DataSpec) {
try {
        for (l in listeners) {
            runCatching {
                l.onTransferInitializing(this, spec, true)
                l.onTransferStart(this, spec, true)
            }
        }
} catch (e: Throwable) { Robustness.log("ParallelHttpDataSource.fireStart", e); throw e }
    }

    private fun fireBytes(n: Int) {
try {
        val spec = dataSpec ?: return
        for (l in listeners) runCatching { l.onBytesTransferred(this, spec, true, n) }
} catch (e: Throwable) { Robustness.log("ParallelHttpDataSource.fireBytes", e); throw e }
    }

    override fun getUri(): Uri? = dataSpec?.uri ?: delegate?.uri ?: fallback?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        (fallback ?: delegate)?.responseHeaders ?: emptyMap()

    /** 26.12.45：只清并行资源，不动 delegate / fallback，供 open 失败回滚复用 */
    private fun resetParallel() {
try {
        runCatching { executor?.shutdownNow() }
        executor = null
        val latches = sliceLatches
        for (l in latches) runCatching { l.countDown() }
        runCatching { channel?.close() }
        channel = null
        tmpFile?.let { runCatching { it.delete() } }
        tmpFile = null
        parallel = false
        sliceLatches = emptyArray()
        sliceState = AtomicIntegerArray(0)
        nextIndex.set(0)
        errorRef.set(null)
} catch (e: Throwable) { Robustness.log("ParallelHttpDataSource.resetParallel", e); throw e }
    }

    override fun close() {
try {
        if (closed && !parallel && delegate == null && fallback == null) return
        closed = true
        val latches = sliceLatches
        for (c in activeCalls) runCatching { c.cancel() }
        activeCalls.clear()
        runCatching { executor?.shutdownNow() }
        executor = null
        // 唤醒所有还在等片的 read，close 后不再有人卡在 latch 上
        for (l in latches) runCatching { l.countDown() }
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
        sliceLatches = emptyArray()
        sliceState = AtomicIntegerArray(0)
        nextIndex.set(0)
        errorRef.set(null)
} catch (e: Throwable) { Robustness.log("ParallelHttpDataSource.close", e); throw e }
    }
}
