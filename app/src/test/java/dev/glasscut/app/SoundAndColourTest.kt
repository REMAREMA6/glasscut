package dev.glasscut.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class SoundAndColourTest {
    @Test fun cubeFilesAreReadAndApplied() {
        val text = StringBuilder("# swap\nTITLE \"s\"\nLUT_3D_SIZE 2\n")
        for (b in 0..1) for (g in 0..1) for (r in 0..1) text.append("$b $g $r\n")
        val pixels = intArrayOf(0xFFFF0000.toInt(), 0xFF204060.toInt())
        parseCube(text.toString())!!.apply(pixels)
        assertArrayEquals(intArrayOf(0xFF0000FF.toInt(), 0xFF604020.toInt()), pixels)
        assertNull(parseCube("LUT_3D_SIZE 2\n0 0 0\n"))
    }

    @Test fun noiseReductionKeepsLengthAndQuietensHiss() {
        val rate = 44100
        val random = Random(1)
        val sound = ShortArray(rate * 3) { i ->
            val tone = if (i in rate until 2 * rate) 8000 * sin(2 * PI * 440 * i / rate) else 0.0
            (tone + random.nextInt(-1000, 1000)).toInt().toShort()
        }
        val denoiser = Denoiser()
        val out = ArrayList<Short>()
        sound.asList().chunked(777).forEach { out.addAll(denoiser.push(it.toShortArray()).asList()) }
        out.addAll(denoiser.finish().asList())
        assertEquals(sound.size, out.size)
        fun loud(list: List<Short>, from: Int) =
            sqrt(list.subList(from, from + rate / 2).sumOf { it.toDouble() * it } / (rate / 2))
        val hiss = loud(out, 2 * rate + rate / 4) / loud(sound.asList(), 2 * rate + rate / 4)
        val tone = loud(out, rate + rate / 4) / loud(sound.asList(), rate + rate / 4)
        assertTrue("hiss kept $hiss", hiss < 0.4)
        assertTrue("tone kept $tone", tone > 0.8)
    }
}
