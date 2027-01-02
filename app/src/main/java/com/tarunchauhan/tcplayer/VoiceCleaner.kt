package com.tarunchauhan.tcplayer

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

class VoiceCleaner : BaseAudioProcessor() {
    private var lastIn = FloatArray(0)
    private var lastOut = FloatArray(0)
    private var alpha = 0.99f
    private var envelope = 0f
    private var floor = 200f
    private var gain = 1f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT)
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        val rc = 1f / (2f * Math.PI.toFloat() * 90f)
        alpha = rc / (rc + 1f / inputAudioFormat.sampleRate)
        lastIn = FloatArray(inputAudioFormat.channelCount)
        lastOut = FloatArray(inputAudioFormat.channelCount)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val channels = lastIn.size
        val output = replaceOutputBuffer(inputBuffer.remaining())
        val frame = FloatArray(channels)
        while (inputBuffer.remaining() >= channels * 2) {
            var peak = 0f
            for (c in 0 until channels) {
                val x = inputBuffer.short.toFloat()
                val y = alpha * (lastOut[c] + x - lastIn[c])
                lastIn[c] = x
                lastOut[c] = y
                frame[c] = y
                peak = maxOf(peak, kotlin.math.abs(y))
            }
            envelope = if (peak > envelope) envelope + (peak - envelope) * 0.02f else envelope * 0.9995f
            floor = if (envelope < floor) maxOf(envelope, 50f) else minOf(floor * 1.00001f, 1500f)
            val target = if (envelope > maxOf(floor * 2.5f, 250f)) 1f else 0.2f
            gain += (target - gain) * if (target > gain) 0.01f else 0.0005f
            for (c in 0 until channels) output.putShort((frame[c] * gain).coerceIn(-32768f, 32767f).toInt().toShort())
        }
        output.flip()
    }
}
