package dev.glasscut.app

import org.junit.Assert.assertEquals
import org.junit.Test

class TimelineTest {
    private val two = Timeline().add("a", 3000).add("b", 3000)

    @Test fun addsUp() = assertEquals(6000, two.durationMs)

    @Test fun splitKeepsLength() {
        val t = two.split(1000)
        assertEquals(listOf(1000L, 2000L, 3000L), t.clips.map { it.durationMs })
        assertEquals(3, t.clips.map { it.id }.toSet().size)
    }

    @Test fun splitAtEdgeDoesNothing() = assertEquals(two, two.split(3000))

    @Test fun speedChangesLength() {
        val t = two.update(two.clips[0].id) { it.copy(speed = 2f) }
        assertEquals(4500, t.durationMs)
        assertEquals(1, t.indexAt(1500))
    }

    @Test fun splitRespectsSpeed() {
        val t = two.update(two.clips[0].id) { it.copy(speed = 2f) }.split(500)
        assertEquals(1000, t.clips[0].endMs)
    }

    @Test fun trims() {
        assertEquals(1000, two.trimStart(1000).clips[0].startMs)
        assertEquals(1000, two.trimEnd(1000).clips[0].endMs)
    }

    @Test fun deleteCopyMove() {
        val (a, b) = two.clips
        assertEquals(listOf("b"), two.delete(a.id).clips.map { it.uri })
        assertEquals(listOf("a", "a", "b"), two.duplicate(a.id).clips.map { it.uri })
        assertEquals(listOf("b", "a"), two.move(b.id, -1).clips.map { it.uri })
        assertEquals(two, two.move(a.id, -1))
    }

    @Test fun undoRedo() {
        val h = History().apply(two).apply(two.split(1000))
        assertEquals(2, h.undo().present.clips.size)
        assertEquals(3, h.undo().redo().present.clips.size)
    }
}
