package dev.glasscut.app

import org.junit.Assert.assertEquals
import org.junit.Test

class BeatCutTest {
    private val beats = listOf(0L, 500, 1000, 1500)

    @Test fun takesTheVideosInTurnAndCarriesOn() {
        val t = beatCut(listOf("a" to 3000L, "b" to 3000L), beats, 2000, "song")
        assertEquals(listOf("a", "b", "a", "b"), t.clips.map { it.uri })
        assertEquals(listOf(0L, 0, 500, 500), t.clips.map { it.startMs })
        assertEquals(2000L, t.durationMs)
        assertEquals("song", t.music)
    }

    @Test fun skipsAVideoThatHasRunOutThenStops() {
        val t = beatCut(listOf("a" to 500L, "b" to 1000L), beats, 2000, "song")
        assertEquals(listOf("a", "b", "b"), t.clips.map { it.uri })
        assertEquals(1500L, t.durationMs)
    }
}
