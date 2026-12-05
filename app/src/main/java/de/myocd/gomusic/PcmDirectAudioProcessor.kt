@file:OptIn(UnstableApi::class)
package de.myocd.gomusic

import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 26.12.22：高位深 PCM **透明直通**闸门（不降位深、不降幅、不削波）。
 *
 * 26.12.20 的 PcmGuard 把 float/24/32bit 统一转成 16-bit 并 clamp 到 ±1，
 * 用户明确拒绝；26.12.21 直接删掉闸门后又仍然炸音。这里走第三条路：
 *
 *  - 32-bit float：输入什么就输出什么，**仍然是 ENCODING_PCM_FLOAT**，
 *    位深、采样率、声道、每个有效样本的数值一个 bit 都不改。
 *    只把 NaN / ±Infinity 替换成 0 —— 这些不是音频样本，写进 AudioTrack
 *    会变成不确定的爆裂噪声；有效样本即便超过 0 dBFS 也原样保留。
 *  - 24 / 32-bit 整型：字节原样复制，不做任何位深转换。
 *  - 16-bit：返回 NOT_SET 旁路，均衡器 / 3D 环绕照常工作。
 *
 * 让高位深链路上有一个 active 且输出格式不变的 processor，
 * DefaultAudioSink 就不会再走内部那条 float→16bit 的整数 wrap 转换
 * （>0 dBFS 样本溢出正是爆裂声的来源）；同时配合禁用 audio offload，
 * 避免 offload DSP 误处理 192kHz / 32-bit float。
 */
@UnstableApi
class PcmDirectAudioProcessor : BaseAudioProcessor() {

    private var mode = MODE_BYPASS

    @Throws(AudioProcessor.UnhandledAudioFormatException::class)
    override fun onConfigure(input: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        mode = when (input.encoding) {
            ENC_FLOAT -> MODE_FLOAT
            ENC_24, ENC_32 -> MODE_DIRECT
            else -> MODE_BYPASS
        }
        // 返回 input 本身：输出格式与输入**完全一致**（同 encoding / 采样率 / 声道）
        return if (mode == MODE_BYPASS) AudioProcessor.AudioFormat.NOT_SET else input
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        when (mode) {
            MODE_FLOAT -> {
                val src = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                val samples = src.remaining() / 4
                if (samples <= 0) return
                val out = replaceOutputBuffer(samples * 4).order(ByteOrder.LITTLE_ENDIAN)
                repeat(samples) {
                    val v = src.float
                    out.putFloat(if (v.isNaN() || v.isInfinite()) 0f else v)
                }
                out.flip()
                inputBuffer.position(inputBuffer.position() + samples * 4)
            }
            MODE_DIRECT -> {
                val n = inputBuffer.remaining()
                if (n <= 0) return
                val out = replaceOutputBuffer(n)
                out.put(inputBuffer.duplicate())
                out.flip()
                inputBuffer.position(inputBuffer.position() + n)
            }
        }
    }

    override fun onFlush() {}
    override fun onReset() { mode = MODE_BYPASS }

    private companion object {
        // 与 media3 C / Android AudioFormat 的编码值一致，避免依赖可选常量
        const val ENC_24 = 3      // ENCODING_PCM_24BIT(_PACKED)
        const val ENC_FLOAT = 4   // ENCODING_PCM_FLOAT
        const val ENC_32 = 5      // ENCODING_PCM_32BIT
        const val MODE_BYPASS = 0
        const val MODE_FLOAT = 1
        const val MODE_DIRECT = 2
    }
}
