package dev.glasscut.app

import org.junit.Assert.assertEquals
import org.junit.Test

class TemplateTest {
    @Test fun keepsTheCutsAndLooksWithNewVideos() {
        val template = Timeline().add("old", 3000).split(1000).update(2) { it.copy(filter = "mono") }
        val made = fillTemplate(template, listOf("new" to 5000L))
        assertEquals(listOf("new", "new"), made.clips.map { it.uri })
        assertEquals(listOf(0L, 1000L), made.clips.map { it.startMs })
        assertEquals(listOf(1000L, 3000L), made.clips.map { it.endMs })
        assertEquals("mono", made.clips[1].filter)
    }

    @Test fun aShortVideoStartsAgain() {
        val template = Timeline().add("a", 2000).add("b", 2000)
        val made = fillTemplate(template, listOf("new" to 3000L))
        assertEquals(listOf(0L, 0L), made.clips.map { it.startMs })
    }
}
