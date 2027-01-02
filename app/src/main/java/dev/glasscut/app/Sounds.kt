package dev.glasscut.app

import android.content.Context
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** Writes 16-bit sound as a WAV file. */
fun writeWav(out: File, samples: ShortArray, size: Int, rate: Int, channels: Int) {
    val bytes = ByteBuffer.allocate(44 + size * 2).order(ByteOrder.LITTLE_ENDIAN)
    bytes.put("RIFF".toByteArray()).putInt(36 + size * 2).put("WAVEfmt ".toByteArray())
    bytes.putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate)
    bytes.putInt(rate * channels * 2).putShort((channels * 2).toShort()).putShort(16)
    bytes.put("data".toByteArray()).putInt(size * 2)
    for (i in 0 until size) bytes.putShort(samples[i])
    out.writeBytes(bytes.array())
}

/** The built-in effects: key to label. They are made here, so there is nothing to license. */
val EFFECTS = listOf("beep" to "Beep", "pop" to "Pop", "whoosh" to "Whoosh", "boom" to "Boom", "ding" to "Ding")

private const val RATE = 44_100

/** How long each effect lasts. */
fun effectMs(key: String): Long = when (key) { "beep" -> 1000; "pop" -> 150; "whoosh" -> 700; else -> 900 }

fun effectSamples(key: String): ShortArray {
    val size = (RATE * effectMs(key) / 1000).toInt()
    val noise = Random(1)
    var smooth = 0.0
    var phase = 0.0
    return ShortArray(size) { i ->
        val t = i.toDouble() / RATE
        val part = i.toDouble() / size
        fun tone(hz: Double): Double {
            phase += 2 * PI * hz / RATE
            return sin(phase)
        }
        val value = when (key) {
            "beep" -> tone(1000.0) * minOf(1.0, minOf(i, size - i) / 400.0)
            "pop" -> tone(700.0 - 500 * part) * exp(-t * 30)
            "whoosh" -> {
                smooth += (noise.nextDouble() * 2 - 1 - smooth) * (0.02 + 0.3 * sin(PI * part))
                smooth * 2.5 * sin(PI * part)
            }
            "boom" -> tone(90.0 - 50 * part) * exp(-t * 4)
            else -> (tone(1320.0) * 0.7 + sin(2 * PI * 1980 * t) * 0.3) * exp(-t * 4)
        }
        (value.coerceIn(-1.0, 1.0) * 26_000).toInt().toShort()
    }
}

fun effectFile(context: Context, key: String): File {
    val file = File(context.filesDir, "effect_$key.wav")
    if (!file.exists()) effectSamples(key).let { writeWav(file, it, it.size, RATE, 1) }
    return file
}

/**
 * The sound as a file lasting [totalMs], silent until it starts, so it lines up in the mix.
 * Slow for long recordings: call off the main thread.
 */
fun placedSound(
    context: Context, sound: Sound, totalMs: Long, repeat: Boolean = false, speech: List<LongRange> = emptyList(),
): Uri? {
    var tone: Tone? = null
    var out = ShortArray(0)
    var at = 0
    var rate = 0
    var channels = 0
    var start = 0
    var skip = 0
    var end = 0
    var found: Boolean
    var before: Int
    val take: (java.nio.ShortBuffer, Int, Int) -> Unit = { samples, r, c ->
        if (out.isEmpty()) {
            rate = r
            channels = c
            out = ShortArray((totalMs * r / 1000).toInt() * c)
            at = (sound.startMs * r / 1000).toInt() * c
            start = at
            skip = (sound.fromMs * r / 1000).toInt() * c
            end = at + (sound.durationMs * r / 1000).toInt() * c
        }
        while (samples.hasRemaining()) {
            val sample = samples.get()
            if (skip > 0) skip--
            else if (at < minOf(end, out.size)) {
                val into = (at - start).toLong() / channels * 1000 / rate
                var level = sound.levelAt(into)
                if (sound.duck < 1f) level *= duckLevel(speech, sound.startMs + into, sound.duck)
                val shaped = (tone ?: Tone(sound.eq, rate, channels).also { tone = it }).run(sample)
                out[at++] = (shaped * level).toInt().coerceIn(-32768, 32767).toShort()
            }
        }
    }
    do {
        before = at
        found = decodeSound(context, sound.uri) { samples, r, c, _ -> take(samples, r, c) }
        // A repeating sound goes round again until the place for it is full.
    } while (repeat && found && at > before && at < minOf(end, out.size))
    if (!found || out.isEmpty()) return null
    val file = File(context.cacheDir, "placed_${sound.id}.wav")
    writeWav(file, out, out.size, rate, channels)
    return Uri.fromFile(file)
}
