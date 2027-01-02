package dev.glasscut.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyframeTest {
    @Test fun curvesBendTheChangeButKeepItsEnds() {
        assertEquals(0.5f, ease(LINEAR, 0.5f), 0.01f)
        assertTrue(ease("0.42:0:1:1", 0.5f) < 0.4f)
        assertTrue(ease("0:0:0.58:1", 0.5f) > 0.6f)
        CURVES.forEach { (curve, _) ->
            assertEquals(0f, ease(curve, 0f), 0.01f)
            assertEquals(1f, ease(curve, 1f), 0.01f)
        }
    }

    @Test fun keyframesCarryRotationAndOpacity() {
        val layer = Layer(1, "x", false, 0, 4000).place(0) { it }.toggleKey(0)
            .place(2000) { it.copy(turn = 90f, opacity = 0f) }
        val half = layer.poseAt(1000)
        assertEquals(45f, half.turn, 0.1f)
        assertEquals(0.5f, half.opacity, 0.01f)
    }

    @Test fun thereAreAtLeastNineteenEffectsAndEachDoesSomething() {
        val names = EFFECT_NAMES.map { it.first } - "none"
        assertTrue(names.size >= 19)
        names.forEach { name ->
            assertTrue(name, (0L..2000L step 33).any { motionAt(name, it) != Motion() })
        }
    }

    @Test fun blendSumsAreRight() {
        val red = 0xFFFF0000.toInt()
        val green = 0xFF00FF00.toInt()
        fun mixed(mode: String) = blendPixels(mode, intArrayOf(red), intArrayOf(green))[0]
        assertEquals(0xFF000000.toInt(), mixed("multiply"))
        assertEquals(0xFFFFFF00.toInt(), mixed("screen"))
        assertEquals(green, mixed("normal"))
        assertEquals(0, blendPixels("screen", intArrayOf(red), intArrayOf(0))[0])
    }

    @Test fun assetsAreSortedByKind() {
        assertEquals(listOf("luts", "fonts", "stickers", null), listOf("a.CUBE", "b.otf", "c.png", "d.txt").map(::assetFolder))
    }
}
