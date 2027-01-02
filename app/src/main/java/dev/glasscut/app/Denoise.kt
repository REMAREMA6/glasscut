package dev.glasscut.app

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val FRAME = 1024
private const val HOP = FRAME / 2
private const val BINS = HOP + 1

/** Frames after which the quietest moment is looked for afresh, about a second and a half. */
private const val SPAN = 130

/**
 * Takes steady noise out of one channel of sound. Each frequency's quietest recent level is taken as
 * the noise there; what does not rise well above it is turned down. Gives back as many samples as it
 * was given.
 */
class Denoiser {
    private val window = FloatArray(FRAME) { sqrt(0.5f - 0.5f * cos(2f * PI.toFloat() * it / FRAME)) }
    // Starts with half a frame of silence, which is dropped again on the way out.
    private val input = FloatArray(FRAME)
    private var filled = HOP
    private val added = FloatArray(FRAME)
    private var skip = HOP
    private var given = 0L
    private var made = 0L

    private val level = FloatArray(BINS)
    private val low = FloatArray(BINS) { Float.MAX_VALUE }
    private val earlier = FloatArray(BINS) { Float.MAX_VALUE }
    private val gain = FloatArray(BINS) { 1f }
    private var frames = 0

    fun push(samples: ShortArray): ShortArray {
        given += samples.size
        return feed(samples)
    }

    /** The samples still held back. */
    fun finish(): ShortArray {
        val left = (given - made).toInt()
        val tail = feed(ShortArray(left + 2 * FRAME))
        return tail.copyOf(left)
    }

    private fun feed(samples: ShortArray): ShortArray {
        val out = ShortArray(samples.size + FRAME)
        var n = 0
        for (s in samples) {
            input[filled++] = s.toFloat()
            if (filled < FRAME) continue
            clean()
            for (i in 0 until HOP) {
                if (skip > 0) skip-- else out[n++] = added[i].toInt().coerceIn(-32768, 32767).toShort()
            }
            added.copyInto(added, 0, HOP, FRAME)
            added.fill(0f, HOP, FRAME)
            input.copyInto(input, 0, HOP, FRAME)
            filled = HOP
        }
        made += n
        return out.copyOf(n)
    }

    private fun clean() {
        val re = FloatArray(FRAME) { input[it] * window[it] }
        val im = FloatArray(FRAME)
        fft(re, im)
        val first = frames == 0
        for (k in 0 until BINS) {
            val power = re[k] * re[k] + im[k] * im[k]
            level[k] = if (first) power else 0.6f * level[k] + 0.4f * power
            low[k] = minOf(low[k], level[k])
            val noise = 3f * minOf(low[k], earlier[k])
            val wanted = (1f - 2f * noise / (level[k] + 1e-3f)).coerceIn(0.08f, 1f)
            gain[k] = 0.5f * gain[k] + 0.5f * wanted
            re[k] *= gain[k]
            im[k] *= gain[k]
            if (k in 1 until HOP) {
                re[FRAME - k] = re[k]
                im[FRAME - k] = -im[k]
            }
        }
        if (++frames % SPAN == 0) {
            low.copyInto(earlier)
            low.fill(Float.MAX_VALUE)
        }
        // The inverse transform is the forward one with the imaginary part mirrored.
        for (i in im.indices) im[i] = -im[i]
        fft(re, im)
        for (i in 0 until FRAME) added[i] += re[i] / FRAME * window[i]
    }

    private fun fft(re: FloatArray, im: FloatArray) {
        var j = 0
        for (i in 1 until FRAME) {
            var bit = FRAME shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        var len = 2
        while (len <= FRAME) {
            val step = -2.0 * PI / len
            for (k in 0 until len / 2) {
                val wr = cos(step * k).toFloat()
                val wi = sin(step * k).toFloat()
                var a = k
                while (a < FRAME) {
                    val b = a + len / 2
                    val tr = re[b] * wr - im[b] * wi
                    val ti = re[b] * wi + im[b] * wr
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                    a += len
                }
            }
            len *= 2
        }
    }
}
