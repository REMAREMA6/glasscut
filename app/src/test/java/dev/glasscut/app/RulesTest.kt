package dev.glasscut.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The plain-logic half of software-rules. */
class RulesTest {
    @Test fun lanesNeverOverlapOnOneRow() {
        val rows = lanes(listOf(Span(1, 0, 1000), Span(2, 500, 1000), Span(3, 1200, 500), Span(4, 0, 100, asked = 3)))
        assertEquals(listOf(0, 1, 0, 2), listOf(1L, 2L, 3L, 4L).map { rows.getValue(it) })
    }

    @Test fun snapTakesEitherEdgeWithinReachOnly() {
        assertEquals(2000L, snap(1900, listOf(0, 2000)))
        assertEquals(1800L, snap(1800, listOf(0, 2000)))
        assertEquals(1000L, snapMove(1100, 1000, listOf(2000)))
        assertEquals(2000L, snapMove(1900, 5000, listOf(2000)))
    }

    @Test fun duckRampsDownAndBack() {
        val spans = speechSpans(listOf(0, 3000, 3000, 0, 3000, 0, 0, 0, 0, 0, 0, 0, 0, 0, 3000), 100)
        assertEquals(listOf(100L..500L, 1400L..1500L), spans)
        assertEquals(0.2f, duckLevel(spans, 300, 0.2f), 0.001f)
        assertEquals(1f, duckLevel(spans, 900, 0.2f), 0.001f)
        assertEquals(0.6f, duckLevel(spans, 650, 0.2f), 0.001f)
    }

    @Test fun toneChangesOnlyWhenAsked() {
        fun peak(eq: Eq, hz: Double): Int {
            val tone = Tone(eq, 44_100, 1)
            return (0 until 44_100).maxOf {
                val out = tone.run((8000 * kotlin.math.sin(2 * Math.PI * hz * it / 44_100)).toInt().toShort())
                if (it > 4000) kotlin.math.abs(out.toInt()) else 0
            }
        }
        assertEquals(peak(Eq(), 100.0), 8000, 10)
        assertTrue(peak(Eq(bass = 9f), 60.0) > 16_000)
        assertTrue(peak(Eq(mid = -12f), 1000.0) < 3000)
        assertTrue(peak(Eq(treble = 9f), 12_000.0) > 16_000)
        val room = Tone(Eq(reverb = 0.8f), 44_100, 1)
        room.run(20_000)
        assertTrue((0 until 8000).any { kotlin.math.abs(room.run(0).toInt()) > 500 })
    }

    private fun assertEquals(actual: Int, expected: Int, slack: Int) =
        assertTrue("expected about $expected, got $actual", kotlin.math.abs(actual - expected) <= slack)

    @Test fun curvePointsSetTheLength() {
        val clip = Clip(1, "a", 4000, curvePoints = listOf(0f to 2f, 1f to 2f))
        assertTrue("${clip.durationMs}", clip.durationMs in 1975..2000)
        val bent = clip.copy(curvePoints = listOf(0f to 1f, 0.5f to 4f, 1f to 1f))
        assertTrue(bent.durationMs < 2500)
        assertEquals(4f, speedOn(bent.curvePoints, 0.5f), 0.001f)
        assertEquals(2.5f, speedOn(bent.curvePoints, 0.25f), 0.001f)
    }

    @Test fun maskFollowsItsTrackingPoints() {
        val mask = Mask(listOf(0f to 0f, 0.2f to 0f, 0.2f to 0.2f, 0f to 0.2f)).track(0, 0f, 0f).track(1000, 0.4f, 0.2f)
        assertEquals(0.2f, mask.pointsAt(500).first().first, 0.001f)
        assertEquals(0.4f, mask.pointsAt(2000).first().first, 0.001f)
    }

    @Test fun wrappedTextNeverRunsPastTheWidth() {
        val lines = wrapText("one two three\n" + "x".repeat(25), 10f) { it.length.toFloat() }
        assertEquals(listOf("one two", "three", "x".repeat(10), "x".repeat(10), "x".repeat(5)), lines)
    }
}
