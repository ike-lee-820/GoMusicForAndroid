@file:OptIn(UnstableApi::class)
package de.myocd.gomusic

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 26.12.20：超高规格 PCM 的防爆音闸门。
 *
 * 症状：播放 12.3 Mbits/sec / 192000 Hz / PCM 32-bit floating point LE 的
 * 音频时出现炸音。两条链路都会踩：
 *
 * 1. MediaCodec / FFmpeg 把 IEEE float PCM 直接以 ENCODING_PCM_FLOAT 送到
 *    AudioTrack，部分设备对 192kHz 浮点输出的重采样/字节解释有问题；
 * 2. float 样本超过 [-1.0, 1.0]（母带/测试文件常有 >0 dBFS），转成整型时
 *    整数溢出 wrap-around，变成满屏爆裂噪声。
 *
 * 这里挂在均衡器 / 环绕之前：把 FLOAT / 24-bit / 32-bit int 统一**先限幅再
 * 转成 16-bit 整型 PCM**，帧数、声道数、采样率都不变，下游 AudioTrack 永远
 * 只收最常见的 16-bit PCM。16-bit 输入直接 bypass，普通歌曲零额外开销。
 */
@UnstableApi
class PcmGuardAudioProcessor : BaseAudioProcessor() {

    private var mode = MODE_BYPASS

    @Throws(AudioProcessor.UnhandledAudioFormatException::class)
    override fun onConfigure(input: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        mode = when (input.encoding) {
            C.ENCODING_PCM_FLOAT -> MODE_FLOAT
            C.ENCODING_PCM_24BIT -> MODE_24
            C.ENCODING_PCM_32BIT -> MODE_32
            else -> MODE_BYPASS
        }
        if (mode == MODE_BYPASS) return AudioProcessor.AudioFormat.NOT_SET
        // 只改编码，采样率与声道交给系统 AudioTrack 重采样（不改帧数才不会变调）
        return AudioProcessor.AudioFormat(
            input.sampleRate, input.channelCount, C.ENCODING_PCM_16BIT,
        )
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val src = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val bytesPerSample = when (mode) {
            MODE_24 -> 3
            MODE_FLOAT, MODE_32 -> 4
            else -> 2
        }
        val samples = src.remaining() / bytesPerSample
        if (samples <= 0) return
        val out = replaceOutputBuffer(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        val sb = out.asShortBuffer()
        when (mode) {
            MODE_FLOAT -> repeat(samples) {
                val f = src.float
                // NaN / ±Inf / 超过 0 dBFS 的样本一律夹到 [-1, 1]，杜绝溢出炸音
                val v = if (f.isNaN()) 0f else f.coerceIn(-1f, 1f)
                sb.put((v * 32767f).toInt().toShort())
            }
            MODE_24 -> repeat(samples) {
                val b0 = src.get().toInt() and 0xFF
                val b1 = src.get().toInt() and 0xFF
                val b2 = src.get().toInt() and 0xFF
                // 24-bit 小端有符号，取高 16 位
                sb.put(((b0 or (b1 shl 8) or (b2 shl 16)) shr 8).toShort())
            }
            MODE_32 -> repeat(samples) {
                // 32-bit int 取高 16 位；ushr 保留符号位语义，不 wrap
                sb.put((src.int ushr 16).toShort())
            }
        }
        out.position(samples * 2)
        out.flip()
        inputBuffer.position(inputBuffer.position() + samples * bytesPerSample)
    }

    override fun onFlush() {}
    override fun onReset() { mode = MODE_BYPASS }

    private companion object {
        const val MODE_BYPASS = 0
        const val MODE_FLOAT = 1
        const val MODE_24 = 2
        const val MODE_32 = 3
    }
}
