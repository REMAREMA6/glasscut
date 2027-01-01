package dev.glasscut.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransitionTest {
    private fun two(kind: String) =
        Timeline().add("a", 3000).add("b", 3000).update(2) { it.copy(transition = kind) }

    @Test fun aDissolveRunsAfterTheCut() {
        val t = two("dissolve")
        assertNull(t.transitionAt(2900))
        assertEquals(Transition("dissolve", 0.5f, 0), t.transitionAt(3250))
        assertNull(t.transitionAt(3500))
    }

    @Test fun aDipIsSharedByBothSidesOfTheCut() {
        val t = two("black")
        assertEquals(Transition("black", 0.5f, 0), t.transitionAt(2875))
        assertEquals(Transition("black", 0f, 0), t.transitionAt(3000))
        assertNull(t.transitionAt(3250))
    }

    @Test fun splittingDoesNotRepeatTheTransition() {
        val t = two("wipe").split(4000)
        assertEquals(listOf("none", "wipe", "none"), t.clips.map { it.transition })
    }
}
