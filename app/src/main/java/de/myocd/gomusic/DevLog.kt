package de.myocd.gomusic

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import okhttp3.FormBody
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import okio.Buffer
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicLong

/**
 * 26.12.26：开发者模式的网络日志。
 *
 * 默认**完全不写文件、不启动线程、不拦截任何东西**（拦截器内部直接放行），
 * 只有「我的」页连点五次开启开发者模式、并在设置里打开「输出网络日志」后生效。
 *
 * 输出：Download/gomusic/log/gomusic-network.log —— **单个文件不设大小上限、
 * 不轮转、不按大小停止写入**。Android 11+ 有「所有文件访问权限」时直接 File 追加，
 * 否则走 MediaStore.Downloads（RELATIVE_PATH=Download/gomusic/log）追加。
 *
 * 每条记录：序号 / 精确时间 / 请求方法 / 完整 URL / 每个 Query 参数 / 全部请求头 /
 * 请求体（FormBody 逐项、文本全文）/ 耗时 / 响应码 / 全部响应头 / 响应正文全文。
 * 音频、封面、APK 等二进制流只记类型与长度，不把字节写进文本日志 —— 否则
 * 播放一首歌就会把几十 MB 二进制塞进内存，反而把播放器拖垮。
 */
object DevLog {

    private const val REL_DIR = "gomusic/log"
    private const val FILE_NAME = "gomusic-network.log"
    /** 单条文本响应的安全阀：防止服务端异常返回超大文本把进程撑爆；不是日志上限 */
    private const val MAX_TEXT_DUMP = 32L * 1024 * 1024
    private const val MAX_BODY_DUMP = 8L * 1024 * 1024

    private val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val seq = AtomicLong(0)
    private val lock = Any()
    private val queue = LinkedBlockingQueue<String>()

    @Volatile private var on = false
    @Volatile private var out: OutputStream? = null
    @Volatile private var pathText = ""
    @Volatile private var bytesWritten = 0L
    @Volatile private var writer: Thread? = null
    @Volatile private var crashInstalled = false
    @Volatile private var initialized = false
    private var appCtx: Context? = null

    fun isOn(): Boolean = on
    fun path(): String = pathText
    fun size(): Long = bytesWritten
    fun sizeText(): String = formatSize(bytesWritten)
    fun dirText(): String = pathText.substringBeforeLast('/')

    private fun now(): String = synchronized(timeFmt) { timeFmt.format(Date()) }

    private fun formatSize(n: Long): String = when {
        n < 1024 -> "$n B"
        n < 1024 * 1024 -> "%.2f KB".format(Locale.US, n / 1024.0)
        n < 1024L * 1024 * 1024 -> "%.2f MB".format(Locale.US, n / (1024.0 * 1024.0))
        else -> "%.2f GB".format(Locale.US, n / (1024.0 * 1024.0 * 1024.0))
    }

    // ------------------------------------------------------------ 生命周期

    /**
     * 26.12.27：**不再由 Activity / Service 在 onCreate 调用**。
     * 26.12.26 把 NmLog.init 接到了这里，而 DevLog.init → Prefs → Http.json
     * → Http.client.devLogged() → DevLog.interceptor，形成一条启动期初始化环；
     * Http 一创建就强制加载 DevLog 类（类里含 MediaStore.Downloads 等
     * API 29+ 符号），部分设备/ART 在类初始化阶段直接抛
     * ExceptionInInitializerError —— 这就是「打开瞬间闪退」。
     * 现在只有 MainViewModel 确认「开发者模式 + 日志开关」都开着才调，
     * 且整段 runCatching，任何异常都吞掉，绝不影响启动。
     */
    fun init(ctx: Context) {
        runCatching {
            appCtx = ctx.applicationContext
            computePath()
            if (initialized) return@runCatching
            initialized = true
            val p = Prefs(ctx)
            setEnabledInternal(p.devMode && p.devLogToFile, writeHeader = true)
        }
    }

    /** 设置页开关：由 MainViewModel 调用（Prefs 已提前写好） */
    fun setEnabled(ctx: Context, enabled: Boolean) {
        runCatching {
            appCtx = ctx.applicationContext
            computePath()
            setEnabledInternal(enabled, writeHeader = enabled)
        }
    }

    private fun setEnabledInternal(enabled: Boolean, writeHeader: Boolean) {
        if (!enabled) {
            on = false
            LogHook.enabled = false
            LogHook.sink = null
            queue.clear()
            synchronized(lock) {
                runCatching { out?.flush(); out?.close() }
                out = null
            }
            return
        }
        val ctx = appCtx ?: run { LogHook.enabled = false; LogHook.sink = null; return }
        synchronized(lock) {
            if (out == null) runCatching { open(ctx) }
        }
        on = out != null
        LogHook.pathText = pathText
        LogHook.bytesWritten = bytesWritten
        LogHook.enabled = on
        // 只有真正打开成功才把 DevLog 挂到间接层（此时才加载本类）
        LogHook.sink = if (on) Sink else null
        if (!on) return
        ensureWriter()
        if (writeHeader) w(header())
    }

    /** DevLog → LogHook 的适配器；默认状态整个 DevLog 类不会被加载 */
    private object Sink : LogHook.Sink {
        override fun note(s: String) { DevLog.note(s) }
        override fun intercept(chain: Interceptor.Chain): Response = DevLog.log(chain)
    }

    private fun computePath() {
        runCatching {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                REL_DIR,
            )
            pathText = File(dir, FILE_NAME).absolutePath
        }.onFailure {
            if (pathText.isBlank()) pathText =
                "/storage/emulated/0/Download/$REL_DIR/$FILE_NAME"
        }
    }

    private fun open(ctx: Context) {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            REL_DIR,
        )
        // 1) 直接写：Android 9 及以下，或已拿到「所有文件访问权限」
        val direct = Build.VERSION.SDK_INT < 29 || runCatching {
            StorageAccess.allFilesGranted(ctx)
        }.getOrDefault(false)
        if (direct) {
            runCatching {
                dir.mkdirs()
                val f = File(dir, FILE_NAME)
                out = FileOutputStream(f, true)
                bytesWritten = f.length()
                pathText = f.absolutePath
            }.onFailure { out = null }
        }
        if (out != null) return
        // 2) Android 10+ 分区存储：MediaStore.Downloads，同名文件继续追加
        if (Build.VERSION.SDK_INT >= 29) {
            runCatching {
                val resolver = ctx.contentResolver
                val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                val sel = "${MediaStore.Downloads.DISPLAY_NAME}=? AND " +
                    "${MediaStore.Downloads.RELATIVE_PATH}=?"
                val args = arrayOf(FILE_NAME, "Download/$REL_DIR/")
                var uri = resolver.query(
                    collection,
                    arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.SIZE),
                    sel, args, null,
                )?.use { c ->
                    if (c.moveToFirst()) {
                        bytesWritten = c.getLong(c.getColumnIndexOrThrow(MediaStore.Downloads.SIZE))
                        ContentUris.withAppendedId(
                            collection, c.getLong(c.getColumnIndexOrThrow(MediaStore.Downloads._ID)),
                        )
                    } else null
                }
                if (uri == null) {
                    val v = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, FILE_NAME)
                        put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                        put(MediaStore.Downloads.RELATIVE_PATH, "Download/$REL_DIR")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    uri = resolver.insert(collection, v)
                        ?: throw IllegalStateException("MediaStore insert 失败")
                    // 立刻结束 pending，进程被杀时文件也仍可见、可继续追加
                    v.clear()
                    v.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, v, null, null)
                    bytesWritten = 0L
                }
                out = resolver.openOutputStream(uri!!, "wa")
                    ?: throw IllegalStateException("openOutputStream 失败")
            }.onFailure { out = null }
        }
    }

    private fun header(): String = buildString {
        append("\n========================================================================\n")
        append("GoMusic 开发者网络日志   开始于 ${now()}\n")
        append("文件：").append(pathText).append('\n')
        append("规则：单文件不设大小上限、不轮转；文本响应全文写入，二进制流只记元数据\n")
        append("提示：Cookie / 登录 token / 认证头已自动脱敏（保留参数名、长度与指纹）；其余 URL、参数、响应正文全文保留\n")
        append("========================================================================\n\n")
    }

    // ------------------------------------------------------------ 写盘

    private fun ensureWriter() {
        if (writer != null) return
        synchronized(lock) {
            if (writer != null) return
            writer = Thread({
                while (true) {
                    try {
                        val first = queue.take()
                        val sb = StringBuilder(first)
                        val rest = ArrayList<String>(128)
                        queue.drainTo(rest, 128)
                        rest.forEach { sb.append(it) }
                        runCatching { raw(sb.toString()) }
                    } catch (e: InterruptedException) {
                        // 继续等下一条
                    } catch (t: Throwable) {
                        // 写线程绝不能死
                    }
                }
            }, "gomusic-devlog").apply { isDaemon = true; start() }
        }
    }

    /** 绝不阻塞网络回调：只入队 */
    fun w(text: String) {
        if (!on || text.isEmpty()) return
        queue.offer(text)
    }

    /** 崩溃路径必须同步落盘，等不到写线程 */
    fun sync(text: String) {
        if (!on || text.isEmpty()) return
        runCatching { raw(text) }
    }

    // ------------------------------------------------------------ 凭据脱敏
    //
    // 26.12.29：26.12.28 的日志把 `cookie=<MUSIC_U=...; __csrf=...>` 整份
    // 明文写进 Download/gomusic/log，用户一贴出来就等于把登录态交出去了。
    // 日志仍按「URL / 参数 / 头 / 响应正文全文」记录，只是把凭据值换成
    // 「长度 + 指纹」：参数名、个数、长度、顺序全部保留，便于排查，
    // 但值本身不可复原、不能拿去登录。
    private val SECRET_NAMES =
        "cookie|set-cookie|authorization|__csrf|csrf_token|csrftoken|token|" +
            "music_u|music_a_t|music_r_t|music_rr|nm_cookie"

    /** 缩进块：`    cookie = xxx` / `    Cookie: xxx`（整行吃到行尾，值里可有空格分号） */
    private val SECRET_LINE = Regex(
        "(?im)^([ \t]*(?:$SECRET_NAMES)[ \t]*[:=][ \t]*)(.+)$"
    )
    /** URL 原文：`...?cookie=xxx&timestamp=...` */
    // 26.12.30：前导只能是 ? 或 &（分号是 cookie 值内部的分隔符，不是查询分隔符）。
    // 之前把 ; 也当前导，响应体里 `;MUSIC_R_T=...` 被误判成 URL 参数，
    // 一路吃到行尾，把整段 JSON 响应截断成不合法文本。现在配合下面的分行
    // scrub，本正则只作用于含 :// 的 URL 行，终止到下一个 & 即可，
    // 这样 cookie 值里未编码的空格 / 分号也能整串盖住。
    private val SECRET_URL = Regex(
        "(?i)([?&](?:$SECRET_NAMES)=)([^&\n\r]+)"
    )
    /** 响应体 JSON：`"cookie":"xxx"` / `"token": "xxx"` */
    private val SECRET_JSON = Regex(
        "(?i)(\"(?:cookie|token|__csrf|csrf_token|csrftoken|music_u|nm_cookie)\"[ \t]*:[ \t]*\")([^\"]*)(\")"
    )

    private fun mask(v: String): String {
        // 只留长度 + 不可逆指纹；连前几位原文都不写，避免拼接复原
        return "[已脱敏 len=${v.length} fp=${Integer.toHexString(v.hashCode())}]"
    }

    /** 写盘前统一过一遍，w() / sync() / header() 三条路径全覆盖 */
    private fun scrub(text: String): String {
        // 26.12.30：分行处理，URL 正则**只**作用于含 :// 的行（真正的 URL 行），
        // 响应体 JSON 行先由 SECRET_JSON 整段替换，两者互不干扰。
        val endsNl = text.endsWith("\n")
        val core = if (endsNl) text.dropLast(1) else text
        val out = core.lines().joinToString("\n") { line ->
            var t = SECRET_JSON.replace(line) { m ->
                m.groupValues[1] + mask(m.groupValues[2]) + m.groupValues[3]
            }
            t = SECRET_LINE.replace(t) { m -> m.groupValues[1] + mask(m.groupValues[2]) }
            if (t.contains("://")) {
                t = SECRET_URL.replace(t) { m -> m.groupValues[1] + mask(m.groupValues[2]) }
            }
            t
        }
        return if (endsNl) out + "\n" else out
    }

    private fun raw(text: String) {
        val bytes = scrub(text).toByteArray(Charsets.UTF_8)
        synchronized(lock) {
            val os = out ?: return
            os.write(bytes)
            os.flush()
            bytesWritten += bytes.size
        }
    }

    fun note(s: String) {
        if (!on || s.isBlank()) return
        w("[NOTE ${now()}] $s\n")
    }

    /** 非 OkHttp 的媒体流（ExoPlayer DefaultHttpDataSource）请求 URL */
    fun media(url: String, extra: String = "") {
        if (!on || url.isBlank()) return
        w(buildString {
            append("\n------------------------------------------------------------------------\n")
            append("[MEDIA ${now()}] 播放器媒体请求\n")
            append("  URL: ").append(url).append('\n')
            if (extra.isNotBlank()) append("  说明: ").append(extra).append('\n')
            append("  正文: 音频/二进制流，不写入文本日志（仅记录 URL 与参数）\n")
            append("------------------------------------------------------------------------\n")
        })
    }

    /** 清空日志文件（保留路径，重新建一个空的同名文件） */
    fun clear(ctx: Context) {
        appCtx = ctx.applicationContext
        val wasOn = on
        on = false
        queue.clear()
        synchronized(lock) {
            runCatching { out?.flush(); out?.close() }
            out = null
        }
        runCatching {
            File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "$REL_DIR/$FILE_NAME",
            ).delete()
        }
        if (Build.VERSION.SDK_INT >= 29) runCatching {
            ctx.contentResolver.delete(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                "${MediaStore.Downloads.DISPLAY_NAME}=? AND " +
                    "${MediaStore.Downloads.RELATIVE_PATH}=?",
                arrayOf(FILE_NAME, "Download/$REL_DIR/"),
            )
        }
        bytesWritten = 0L
        if (wasOn) setEnabledInternal(true, writeHeader = true)
    }

    // ------------------------------------------------------------ 内容判定

    private fun textLike(ct: MediaType?): Boolean {
        if (ct == null) return false
        val type = ct.type.lowercase()
        val sub = ct.subtype.lowercase()
        return type == "text" || sub.contains("json") || sub.contains("xml") ||
            sub.contains("javascript") || sub.contains("urlencoded") ||
            sub == "html" || sub == "plain" || sub == "csv" ||
            sub.endsWith("+json") || sub.endsWith("+xml")
    }

    private fun isTextResponse(r: Response): Boolean =
        textLike(r.body?.contentType()) || r.header("Content-Type")?.let {
            it.contains("json", true) || it.contains("xml", true) ||
                it.contains("text", true) || it.contains("javascript", true)
        } == true

    // ------------------------------------------------------------ OkHttp 拦截器

    /**
     * 26.12.27：从 val interceptor 改成普通函数，配合下面的**惰性** devLogged。
     * 这样 object Http 初始化时只创建一个 lambda，不会加载 DevLog 类。
     */
    fun log(chain: Interceptor.Chain): Response {
        if (!on) return chain.proceed(chain.request())
        val id = seq.incrementAndGet()
        val req = chain.request()
        val t0 = System.nanoTime()
        val sb = StringBuilder()
        sb.append("\n========================================================================\n")
            .append("[#").append(id).append("] ").append(now()).append('\n')
            .append(">>> REQUEST\n")
            .append("  Method: ").append(req.method).append('\n')
            .append("  URL: ").append(req.url.toString()).append('\n')
        // 完整 URL 已给出，再把每个参数拆开列一遍（含多值参数）
        val names = req.url.queryParameterNames
        if (names.isEmpty()) {
            sb.append("  Query: (无)\n")
        } else {
            sb.append("  Query 参数（").append(names.size).append(" 项）:\n")
            for (n in names) {
                for (v in req.url.queryParameterValues(n)) {
                    sb.append("    ").append(n).append(" = ").append(v ?: "(空)").append('\n')
                }
            }
        }
        sb.append("  Headers:\n")
        val rh = req.headers
        for (i in 0 until rh.size) {
            sb.append("    ").append(rh.name(i)).append(": ").append(rh.value(i)).append('\n')
        }
        sb.append("  Body:\n")
        val body = req.body
        when {
            body == null -> sb.append("    (无)\n")
            body is FormBody -> {
                sb.append("    application/x-www-form-urlencoded\n")
                for (i in 0 until body.size) {
                    sb.append("    ").append(body.name(i)).append(" = ")
                        .append(body.value(i)).append('\n')
                }
            }
            else -> {
                val len = runCatching { body.contentLength() }.getOrDefault(-1L)
                if (textLike(body.contentType()) && (len < 0 || len <= MAX_BODY_DUMP)) {
                    val buf = Buffer()
                    runCatching { body.writeTo(buf) }
                    val text = runCatching {
                        buf.readString(Charsets.UTF_8)
                    }.getOrDefault("[请求体读取失败]")
                    text.lines().forEach { sb.append("    ").append(it).append('\n') }
                } else {
                    sb.append("    [非文本/超大请求体 ").append(len)
                        .append(" 字节，类型 ").append(body.contentType())
                        .append("，不写入]\n")
                }
            }
        }

        val resp = try {
            chain.proceed(req)
        } catch (e: Exception) {
            sb.append("<<< ERROR  ").append(e.javaClass.name).append(": ")
                .append(e.message ?: "").append('\n')
            e.stackTrace.take(20).forEach {
                sb.append("    at ").append(it.toString()).append('\n')
            }
            sb.append("<<< 耗时 ").append((System.nanoTime() - t0) / 1_000_000).append(" ms\n")
                .append("========================================================================\n")
            runCatching { w(sb.toString()) }
            throw e
        }

        val cost = (System.nanoTime() - t0) / 1_000_000
        sb.append("<<< RESPONSE  ").append(cost).append(" ms\n")
            .append("  Status: ").append(resp.code).append(' ')
            .append(resp.message).append("  (").append(resp.protocol).append(")\n")
            .append("  Headers:\n")
        val sh = resp.headers
        for (i in 0 until sh.size) {
            sb.append("    ").append(sh.name(i)).append(": ").append(sh.value(i)).append('\n')
        }
        val rb = resp.body
        val ct = rb?.contentType()
        val len = runCatching { rb?.contentLength() ?: -1L }.getOrDefault(-1L)
        sb.append("  Body: type=").append(ct ?: "(未声明)")
            .append(" length=").append(len).append('\n')
        when {
            rb == null -> sb.append("    (无响应体)\n")
            !isTextResponse(resp) -> sb.append("    [二进制响应，全文不写入：type=")
                .append(ct).append(" length=").append(len).append("]\n")
            len > MAX_TEXT_DUMP -> sb.append("    [文本响应超过 ")
                .append(MAX_TEXT_DUMP).append(" 字节安全阀，跳过正文]\n")
            else -> {
                // peekBody 不消耗响应流；文本响应**完整**写入，不截断
                val text = runCatching {
                    resp.peekBody(Long.MAX_VALUE).string()
                }.getOrElse { "[响应体读取失败：${it.message}]" }
                sb.append("    正文全文（").append(text.length).append(" 字符）:\n")
                text.lines().forEach { sb.append("    ").append(it).append('\n') }
            }
        }
        sb.append("<<< END [#").append(id).append("]\n")
            .append("========================================================================\n")
        runCatching { w(sb.toString()) }
        return resp
    }

    // ------------------------------------------------------------ 崩溃（可选）

    fun installCrashHandler(ctx: Context) {
        if (crashInstalled) return
        crashInstalled = true
        appCtx = ctx.applicationContext
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            if (on) runCatching {
                sync(buildString {
                    append("\n!!! CRASH ").append(now()).append(" thread=").append(t.name).append('\n')
                    append(e.stackTraceToString()).append('\n')
                })
            }
            old?.uncaughtException(t, e)
        }
    }
}

/**
 * 26.12.27：给所有 OkHttpClient.Builder 挂**惰性**拦截器。
 *
 * 26.12.26 版这里写的是 `addInterceptor(DevLog.interceptor)` —— 构造
 * Http.client 时就会读取 DevLog 的字段，**强制在启动期加载 DevLog 类**。
 * 现在只在每次请求真正执行时才判断开关；未开启时连 DevLog 类都不加载，
 * 启动链路完全不碰开发者日志。
 */
fun OkHttpClient.Builder.devLogged(): OkHttpClient.Builder =
    addInterceptor { chain ->
        // 26.12.28：这里**只能**出现 LogHook —— 绝不能写 DevLog 类型，
        // 否则 ART 在验证本 lambda 类时就会链接 DevLog，启动期直接崩。
        val s = LogHook.sink
        if (s == null) chain.proceed(chain.request())
        else runCatching { s.intercept(chain) }
            .getOrElse { chain.proceed(chain.request()) }
    }
