@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.glasscut.app

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

/** [Denoiser] on every channel of a clip's sound. */
class DenoiseAudio : BaseAudioProcessor() {
    private var channels = emptyList<Denoiser>()

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val count = channels.size
        val frames = inputBuffer.remaining() / (2 * count)
        val split = List(count) { ShortArray(frames) }
        for (i in 0 until frames) for (c in 0 until count) split[c][i] = inputBuffer.short
        write(channels.mapIndexed { c, denoiser -> denoiser.push(split[c]) }, ByteArray(0))
    }

    override fun onQueueEndOfStream() {
        // Keep anything not collected yet in front of the tail.
        val waiting = super.getOutput()
        val kept = ByteArray(waiting.remaining()).also { waiting.get(it) }
        write(channels.map { it.finish() }, kept)
    }

    private fun write(parts: List<ShortArray>, before: ByteArray) {
        val frames = parts.firstOrNull()?.size ?: 0
        val size = before.size + frames * parts.size * 2
        if (size == 0) return
        val out = replaceOutputBuffer(size)
        out.put(before)
        for (i in 0 until frames) parts.forEach { out.putShort(it[i]) }
        out.flip()
    }

    override fun onFlush() {
        channels = List(inputAudioFormat.channelCount.coerceAtLeast(0)) { Denoiser() }
    }

    override fun onReset() {
        channels = emptyList()
    }
}
