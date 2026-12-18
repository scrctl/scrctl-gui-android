package org.scrctl.android.gui.ui.session

import org.junit.Assert.assertEquals
import org.junit.Test

class GestureMotionTest {
    private fun swipe(ms: Long, count: Int = 20, density: Float = 1f, settings: GestureSettings = GestureSettings()): Int {
        val scroll = GestureMotion(settings, 0)
        var total = 0
        for (i in 1..count) {
            scroll.move(0f, -150f * density / count, ms * i / count, density, 2.4f * density) { dx, dy ->
                assertEquals(0, dx)
                total += dy
            }
        }
        return total
    }

    @Test fun fasterSwipeAtSameDistance() {
        assertEquals(81, swipe(500))
        assertEquals(162, swipe(75))
        assertEquals(swipe(75), swipe(75, 15, 4f))
        assertEquals(swipe(500), swipe(75, settings = GestureSettings(accelerate = false)))
    }

    @Test fun pointerAndScrollAreIndependent() {
        fun gain(settings: GestureSettings, pointer: Boolean) =
            GestureMotion(settings, 0).gain(20f, 0f, 10, 1f, pointer)
        val defaults = GestureSettings()
        assertEquals(1f, gain(defaults, true), 0.001f)
        assertEquals(2.6f, gain(defaults, false), 0.001f)
        val custom = defaults.copy(pointer = GestureSpeed.Fast, pointerAccelerate = true, accelerate = false)
        assertEquals(3.2f, gain(custom, true), 0.001f)
        assertEquals(1.3f, gain(custom, false), 0.001f)
    }

    @Test fun presetsAndDensity() {
        assertEquals(46, swipe(500, settings = GestureSettings(GestureSpeed.Slow)))
        assertEquals(125, swipe(500, settings = GestureSettings(GestureSpeed.Fast)))
        assertEquals(swipe(500), swipe(500, 100, 4f))
    }

    @Test fun fractionalTravelAndBurstLimit() {
        val scroll = GestureMotion(GestureSettings(), 0)
        val events = mutableListOf<Pair<Int, Int>>()
        fun move(x: Float, y: Float) = scroll.move(x, y, 0, 1f, 1.3f) { dx, dy -> events.add(dx to dy) }
        move(0.5f, 0f)
        move(0.5f, 0f)
        move(200f, -200f)
        move(-1f, 1f)
        assertEquals(listOf(-1 to 0, -32 to 32, 1 to -1), events)
    }
}
