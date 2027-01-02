@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.glasscut.app

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Bass, middle and treble in decibels, and how much echo of a room, from 0 to 1. */
data class Eq(val bass: Float = 0f, val mid: Float = 0f, val treble: Float = 0f, val reverb: Float = 0f) {
    val isFlat get() = bass == 0f && mid == 0f && treble == 0f && reverb == 0f
}

/** A two-pole filter in the shapes of the Audio EQ Cookbook (R. Bristow-Johnson). */
private class Biquad(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
    private val c = doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    private var x1 = 0.0
    private var x2 = 0.0
    private var y1 = 0.0
    private var y2 = 0.0

    fun run(x: Double): Double {
        val y = c[0] * x + c[1] * x1 + c[2] * x2 - c[3] * y1 - c[4] * y2
        x2 = x1; x1 = x; y2 = y1; y1 = y
        return y
    }
}

private fun shelf(rate: Int, hz: Double, db: Float, high: Boolean): Biquad {
    val a = 10.0.pow(db / 40.0)
    val w = 2 * PI * hz / rate
    val alpha = sin(w) / 2 * sqrt(2.0)
    val c = cos(w)
    val r = 2 * sqrt(a) * alpha
    val s = if (high) -1.0 else 1.0
    return Biquad(
        a * ((a + 1) - s * (a - 1) * c + r), s * 2 * a * ((a - 1) - s * (a + 1) * c), a * ((a + 1) - s * (a - 1) * c - r),
        (a + 1) + s * (a - 1) * c + r, s * -2 * ((a - 1) + s * (a + 1) * c), (a + 1) + s * (a - 1) * c - r,
    )
}

private fun peak(rate: Int, hz: Double, db: Float): Biquad {
    val a = 10.0.pow(db / 40.0)
    val w = 2 * PI * hz / rate
    val alpha = sin(w) / (2 * 0.8)
    return Biquad(1 + alpha * a, -2 * cos(w), 1 - alpha * a, 1 + alpha / a, -2 * cos(w), 1 - alpha / a)
}

/** Echoes that die away: four combs into two all-passes (Schroeder's arrangement). */
private class Room(rate: Int) {
    private class Line(val buffer: DoubleArray, var at: Int = 0) {
        fun next(write: (Double) -> Double): Double {
            val out = buffer[at]
            buffer[at] = write(out)
            at = (at + 1) % buffer.size
            return out
        }
    }

    private fun line(ms: Double, rate: Int) = Line(DoubleArray((ms * rate / 1000).toInt().coerceAtLeast(1)))
    private val combs = listOf(29.7, 37.1, 41.1, 43.7).map { line(it, rate) }
    private val passes = listOf(5.0, 1.7).map { line(it, rate) }

    fun run(x: Double): Double {
        var sum = combs.sumOf { comb -> comb.next { x + it * 0.78 } } / 4
        passes.forEach { pass ->
            val input = sum
            val held = pass.next { input + it * 0.7 }
            sum = held - input * 0.7
        }
        return sum
    }
}

/** Applies [eq] to interleaved 16-bit samples, one at a time and in order. */
class Tone(private val eq: Eq, rate: Int, private val channels: Int) {
    private val filters = List(channels) {
        listOfNotNull(
            if (eq.bass != 0f) shelf(rate, 150.0, eq.bass, false) else null,
            if (eq.mid != 0f) peak(rate, 1000.0, eq.mid) else null,
            if (eq.treble != 0f) shelf(rate, 4000.0.coerceAtMost(rate * 0.4), eq.treble, true) else null,
        )
    }
    private val rooms = if (eq.reverb > 0f) List(channels) { Room(rate) } else emptyList()
    private var channel = 0

    fun run(sample: Short): Short {
        if (eq.isFlat) return sample
        var x = sample.toDouble()
        filters[channel].forEach { x = it.run(x) }
        if (rooms.isNotEmpty()) x += rooms[channel].run(x) * eq.reverb
        channel = (channel + 1) % channels
        return x.toInt().coerceIn(-32768, 32767).toShort()
    }
}

/** [Tone] on a clip's own sound. */
class ToneProcessor(private val eq: Eq) : BaseAudioProcessor() {
    private var tone: Tone? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val t = tone ?: Tone(eq, inputAudioFormat.sampleRate, inputAudioFormat.channelCount).also { tone = it }
        val out = replaceOutputBuffer(inputBuffer.remaining())
        while (inputBuffer.hasRemaining()) out.putShort(t.run(inputBuffer.short))
        out.flip()
    }

    override fun onFlush() { tone = null }
}

/** Where speech is heard: stretches of [levels] (one per [windowMs]) above [threshold], short gaps joined. */
fun speechSpans(levels: List<Int>, windowMs: Long, threshold: Int = 1500): List<LongRange> {
    val spans = mutableListOf<LongRange>()
    levels.forEachIndexed { i, level ->
        if (level < threshold) return@forEachIndexed
        val from = i * windowMs
        val to = from + windowMs
        val last = spans.lastOrNull()
        if (last != null && from - last.last <= 400) spans[spans.lastIndex] = last.first..to else spans += from..to
    }
    return spans
}

const val DUCK_DOWN_MS = 150L
const val DUCK_UP_MS = 300L

/** The level, from 1 down to [duck], of a sound at [ms] on the timeline given where speech is. */
fun duckLevel(spans: List<LongRange>, ms: Long, duck: Float): Float {
    var amount = 0f
    spans.forEach {
        val near = when {
            ms < it.first -> 1f - (it.first - ms).toFloat() / DUCK_DOWN_MS
            ms > it.last -> 1f - (ms - it.last).toFloat() / DUCK_UP_MS
            else -> 1f
        }
        amount = maxOf(amount, near)
    }
    return 1f - (1f - duck) * amount.coerceIn(0f, 1f)
}

/** When speech is heard on the timeline, from every sound and clip marked as voice. Slow. */
fun voiceSpans(context: Context, timeline: Timeline): List<LongRange> {
    val spans = mutableListOf<LongRange>()
    timeline.sounds.filter { it.voice }.forEach { s ->
        val levels = runCatching { soundLevels(context, s.uri, 50) }.getOrDefault(emptyList())
        speechSpans(levels, 50).forEach {
            val from = maxOf(it.first - s.fromMs, 0)
            val to = minOf(it.last - s.fromMs, s.durationMs)
            if (to > from) spans += (s.startMs + from)..(s.startMs + to)
        }
    }
    timeline.clips.forEachIndexed { i, clip ->
        if (!clip.voice || clip.muted) return@forEachIndexed
        val levels = runCatching { soundLevels(context, clip.uri, 50) }.getOrDefault(emptyList())
        speechSpans(levels, 50).forEach {
            val from = maxOf(it.first, clip.startMs)
            val to = minOf(it.last, clip.endMs)
            if (to > from) spans += (timeline.startOf(i) + clip.localAt(from))..(timeline.startOf(i) + clip.localAt(to))
        }
    }
    return spans.sortedBy { it.first }
}

private val waves = java.util.concurrent.ConcurrentHashMap<String, List<Int>>()

/** Loudness every 50 ms of a file, kept once read; empty if it has no sound. */
fun waveform(context: Context, uri: String): List<Int> =
    waves.getOrPut(uri) { runCatching { soundLevels(context, uri, 50) }.getOrDefault(emptyList()) }

/** The owner's own sounds, kept by the app so they can be used in any project. */
object Library {
    private fun folder(context: Context) = File(context.filesDir, "library").apply { mkdirs() }

    fun list(context: Context): List<File> = folder(context).listFiles().orEmpty().sortedBy { it.name }

    fun add(context: Context, name: String, source: java.io.InputStream): File {
        val file = File(folder(context), name.replace(Regex("[^A-Za-z0-9 ._-]"), "_").ifBlank { "sound" })
        source.use { input -> file.outputStream().use { input.copyTo(it) } }
        return file
    }
}
