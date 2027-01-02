package dev.glasscut.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class EffectsTest {
    @Test fun layersStayWithTheirMomentWhenTheCutBeforeGoes() {
        val old = Timeline().add("a", 3000).add("b", 3000).addLayer("x", false, 4000, 1000)
        val next = followClips(old, old.delete(1))
        assertEquals(listOf(1000L), next.layers.map { it.startMs })
        assertEquals(emptyList<Layer>(), followClips(old, old.delete(2)).layers)
    }

    @Test fun anyColourCanBeKeyedOut() {
        val red = 0xFFFF0000.toInt()
        val grey = 0xFF808080.toInt()
        val pixels = intArrayOf(red, 0xFF0000FF.toInt(), grey)
        removeColour(pixels, "hue:350:30")
        assertArrayEquals(intArrayOf(0, 0xFF0000FF.toInt(), grey), pixels)
    }

    @Test fun aLockedFileNeedsTheRightPassword() {
        val out = ByteArrayOutputStream()
        Lock.seal(out, "open sesame").use { it.write("hello".toByteArray()) }
        fun read(password: String) = Lock.open(ByteArrayInputStream(out.toByteArray()), password).readBytes()
        assertEquals("hello", read("open sesame").decodeToString())
        listOf("", "wrong").forEach {
            val failed = runCatching { read(it) }.exceptionOrNull()
            assertEquals(NeedsPassword::class.java, failed?.javaClass)
        }
    }
}
