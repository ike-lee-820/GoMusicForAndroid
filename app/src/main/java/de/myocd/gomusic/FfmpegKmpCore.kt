@file:OptIn(UnstableApi::class)
package de.myocd.gomusic

import android.content.Context
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink

/**
 * 播放内核：FFmpeg 解码优先 + 均衡器 PCM 链路。
 *
 * 「功能完全不变」是硬要求：MediaSession / 通知 / 锁屏 / 队列 / 进度 /
 * 音频焦点 / 唤醒锁 / 边播边缓存 / 音质切换全部继续由 Media3 驱动，
 * 这里只替换解码器，并在解码后的 PCM 上挂一条音效链。
 *
 * FFmpegKMP 的 Maven 模块只有 Kotlin API，native FFmpeg 运行时需要本地
 * NDK 编译（且要求 Kotlin 2.4.20）；它的 AudioPlayer 又直出 AudioTrack、
 * 不带会话与通知。Google 的 media3 FFmpeg 解码扩展同样只发布 Java 壳，
 * 不发布带 .so 的 AAR。因此内核做成可插拔：检测到 FFmpeg 渲染器就
 * 优先用 libavcodec 解码，没带原生库时自动由 MediaCodec 接管 ——
 * 控制面一行不改，两种情况下播放能力完全一致。
 * EQ 参数体系按 FFmpegKMP 的 filter graph / 规范 1.0 落到自写双二阶链上。
 */
object EqBridge {
    @Volatile var config: EqConfig = EQ_FLAT
    @Volatile private var processor: EqAudioProcessor? = null

    /** 服务重建时挂上新的处理器，并把当前配置补回去 */
    fun attach(p: EqAudioProcessor) {
        processor = p
        p.apply(config)
    }

    /** UI 改配置时即刻生效（同一进程，无需跨进程通信） */
    fun apply(cfg: EqConfig) {
        config = cfg
        runCatching { processor?.apply(cfg) }
            .onFailure { NmLog.note("均衡器应用失败：${it.message}") }
    }
}

@UnstableApi
fun buildKernelRenderersFactory(
    ctx: Context,
    eq: EqAudioProcessor,
    surround: SurroundAudioProcessor,
): DefaultRenderersFactory {
    // FFmpeg 渲染器是反射加载的：把 decoder_ffmpeg 的 AAR 放进 app/libs 就会命中，
    // 没带原生库也不会崩，MediaCodec 照常接管。日志里能直接看到当前内核。
    val ffmpeg = runCatching {
        Class.forName("androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer")
        true
    }.getOrDefault(false)
    NmLog.note(
        if (ffmpeg) "播放内核：FFmpeg(libavcodec) 解码优先，均衡器 PCM 链路已挂载"
        else "播放内核：未随包提供 FFmpeg 原生库，使用 MediaCodec；均衡器 PCM 链路已挂载",
    )
    // DefaultRenderersFactory 没有公开的 setAudioProcessors，音效链要通过
    // AudioSink 注入；1.4.1 的 buildAudioSink 是三参数版本。
    // 26.12.22：链首挂 PcmDirectAudioProcessor —— 24/32-bit（含 32-bit float）
    // **原样直出、不降位深、不降幅**，只清掉 NaN/Inf 这类无效样本；16-bit
    // 自动旁路，均衡器与环绕照常。它输出格式与输入完全一致，让 sink 不再
    // 走内部 float→16bit 的整数 wrap 转换（>0 dBFS 样本溢出即爆裂声）。
    val direct = PcmDirectAudioProcessor()
    val f = object : DefaultRenderersFactory(ctx) {
        @Suppress("DEPRECATION")
        protected override fun buildAudioSink(
            context: Context,
            enableFloatOutput: Boolean,
            enableAudioTrackPlaybackParams: Boolean,
        ): AudioSink {
            val sink = DefaultAudioSink.Builder(context)
                // 显式打开浮点输出：高位深原样交给系统 AudioTrack
                .setEnableFloatOutput(true)
                // 26.12.23：倍速/变调交给 media3 的 PCM 处理器，不让
                // AudioTrack 在 float 链上用 PlaybackParams 重采样（设备 DSP
                // 对 192kHz / 32-bit float 极易产生爆裂噪声）
                .setEnableAudioTrackPlaybackParams(false)
                .setAudioProcessors(arrayOf<AudioProcessor>(direct, eq, surround))
            // 26.12.23：sink 级 offload 也明确关掉（不同 media3 版本有此方法）
            runCatching {
                sink.javaClass
                    .getMethod("setEnableAudioOffload", java.lang.Boolean.TYPE)
                    .invoke(sink, false)
            }
            return sink.build()
        }
    }
    f.setEnableAudioFloatOutput(true)
    f.setExtensionRendererMode(
        if (ffmpeg) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
        else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON,
    )
    return f
}

/**
 * 26.12.22：禁用音频 offload。offload 把 PCM 直接交给设备 DSP，对
 * 192kHz / 32-bit float / 24-32bit int 这类非标准规格支持极差，是
 * 「高位深一播就炸音」最常见的来源；普通音质走非 offload 路径没有损失。
 *
 * 不同 media3 版本暴露的开关不同，用反射探测两条候选，编译期零依赖，
 * 命中哪条用哪条，都不存在就跳过（由上面的直通闸门兜住）。
 */
@UnstableApi
fun disableAudioOffload(builder: ExoPlayer.Builder, renderers: DefaultRenderersFactory) {
    runCatching {
        renderers.javaClass
            .getMethod("setEnableAudioOffload", java.lang.Boolean.TYPE)
            .invoke(renderers, false)
    }
    runCatching {
        for (name in listOf(
            "androidx.media3.exoplayer.audio.AudioOffloadPreferences",
            "androidx.media3.common.AudioOffloadPreferences",
        )) {
            val c = runCatching { Class.forName(name) }.getOrNull() ?: continue
            // 26.12.23：不再拼 "$name$Builder" 字符串（不同混淆/版本可能找不到），
            // 直接从外层类里找 Builder 内部类，命中率更高
            val bc = c.declaredClasses.firstOrNull { it.simpleName == "Builder" }
                ?: runCatching { Class.forName("$name\$Builder") }.getOrNull()
                ?: continue
            val disabled = runCatching {
                c.getField("AUDIO_OFFLOAD_MODE_DISABLED").getInt(null)
            }.getOrDefault(0)
            val b = bc.getDeclaredConstructor().newInstance()
            bc.getMethod("setAudioOffloadMode", java.lang.Integer.TYPE).invoke(b, disabled)
            val pref = bc.getMethod("build").invoke(b)
            builder.javaClass.getMethod("setAudioOffloadPreferences", c).invoke(builder, pref)
            break
        }
    }
}
