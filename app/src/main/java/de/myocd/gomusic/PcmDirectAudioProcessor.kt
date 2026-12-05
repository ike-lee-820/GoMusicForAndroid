@file:OptIn(UnstableApi::class)
package de.myocd.gomusic

import android.media.AudioManager
import android.media.AudioTrack
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil

/**
 * 26.12.22/23：高位深 PCM **透明直通**闸门（不降位深、不降幅、不削波）。
 *
 * 26.12.20 的 PcmGuard 把 float/24/32bit 统一转成 16-bit 并 clamp 到 ±1，
 * 用户明确拒绝；26.12.21 删掉闸门直出后仍炸音。这里走第三条路：
 *
 *  - 32-bit float：输出**仍是 ENCODING_PCM_FLOAT**，位深、声道、每个有效
 *    样本的数值一个 bit 都不改。只把 NaN / ±Infinity 替换成 0 —— 这些不是
 *    音频样本，写进 AudioTrack 会变成不确定的爆裂噪声；超过 0 dBFS 的
 *    样本（1.7、-2.3…）原样保留。
 *  - 24 / 32-bit 整型：字节原样复制，不做任何位深转换。
 *  - 16-bit：返回 NOT_SET 旁路，均衡器 / 3D 环绕照常工作。
 *
 * 26.12.23：额外把**采样率**钳到设备 AudioTrack 的原生值。
 * 192000 Hz 的 ENCODING_PCM_FLOAT 在绝大多数 Android 设备上不被支持，
 * 系统要么拒绝建轨、要么按错误格式解释字节，正是「依旧严重炸音」的
 * 设备侧根因。做法是整数倍抽帧（每组取第一帧，**不对样本做任何运算**），
 * 同时把输出采样率除以同一倍数 —— 时长与音调都不变，样本值一个不改，
 * 位深与电平也完全不动。普通 44.1/48kHz 音源 ratio=1，链路零变化。
 */
@UnstableApi
class PcmDirectAudioProcessor : BaseAudioProcessor() {

    private var mode = MODE_BYPASS
    private var ratio = 1
    private var channels = 2
    private var bytesPerSample = 2

    /** 设备原生输出采样率；取不到按 48kHz 兜底 */
    private val nativeRate: Int = runCatching {
        AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC)
    }.getOrDefault(0).takeIf { it > 0 } ?: 48_000

    @Throws(AudioProcessor.UnhandledAudioFormatException::class)
    override fun onConfigure(input: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = input.encoding
        mode = when (enc) {
            ENC_FLOAT -> MODE_FLOAT
            ENC_24, ENC_32 -> MODE_DIRECT
            else -> MODE_BYPASS
        }
        if (mode == MODE_BYPASS) return AudioProcessor.AudioFormat.NOT_SET
        channels = input.channelCount.coerceAtLeast(1)
        // 24-bit packed 是 3 字节/样本，float 与 32-bit int 是 4 字节
        bytesPerSample = if (enc == ENC_24) 3 else 4
        // 只有超过设备原生采样率才抽帧，普通音质 ratio 恒为 1
        ratio = if (input.sampleRate > nativeRate)
            ceil(input.sampleRate.toDouble() / nativeRate.toDouble()).toInt().coerceAtLeast(1)
        else 1
        val outRate = (input.sampleRate / ratio).coerceAtLeast(8_000)
        // encoding 原样返回；仅采样率按设备能力钳制
        return AudioProcessor.AudioFormat(outRate, input.channelCount, input.encoding)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val src = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val samples = src.remaining() / bytesPerSample
        if (samples <= 0) return
        val frames = samples / channels
        if (frames <= 0) return
        val used = frames * channels * bytesPerSample
        val outFrames = (frames + ratio - 1) / ratio
        val out = replaceOutputBuffer(outFrames * channels * bytesPerSample)
            .order(ByteOrder.LITTLE_ENDIAN)
        val frameBytes = channels * bytesPerSample
        when (mode) {
            MODE_FLOAT -> {
                for (f in 0 until outFrames) {
                    val base = f * ratio * frameBytes
                    if (base + frameBytes > used) break
                    for (ch in 0 until channels) {
                        val v = src.getFloat(base + ch * 4)
                        out.putFloat(if (v.isNaN() || v.isInfinite()) 0f else v)
                    }
                }
            }
            else -> {
                for (f in 0 until outFrames) {
                    val base = f * ratio * frameBytes
                    if (base + frameBytes > used) break
                    // 整型高位深：字节原样复制，不做任何转换/缩放
                    for (i in 0 until frameBytes) out.put(src.get(base + i))
                }
            }
        }
        out.flip()
        inputBuffer.position(inputBuffer.position() + used)
    }

    override fun onFlush() {}
    override fun onReset() { mode = MODE_BYPASS; ratio = 1 }

    private companion object {
        // 与 Android AudioFormat / media3 C 的编码值一致，避免依赖可选常量
        const val ENC_24 = 3      // ENCODING_PCM_24BIT(_PACKED)
        const val ENC_FLOAT = 4   // ENCODING_PCM_FLOAT
        const val ENC_32 = 5      // ENCODING_PCM_32BIT
        const val MODE_BYPASS = 0
        const val MODE_FLOAT = 1
        const val MODE_DIRECT = 2
    }
}
