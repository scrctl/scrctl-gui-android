package org.scrctl.android.gui.ui.session

import org.junit.Assert.assertEquals
import org.junit.Test

class HpScrollTest {
    private fun swipe(ms: Long, count: Int = 20, density: Float = 1f, settings: HpScrollSettings = HpScrollSettings()): Int {
        val scroll = HpScroll(settings, 0)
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
        assertEquals(swipe(500), swipe(75, settings = HpScrollSettings(accelerate = false)))
    }

    @Test fun presetsAndDensity() {
        assertEquals(46, swipe(500, settings = HpScrollSettings(HpScrollSpeed.Slow)))
        assertEquals(125, swipe(500, settings = HpScrollSettings(HpScrollSpeed.Fast)))
        assertEquals(swipe(500), swipe(500, 100, 4f))
    }

    @Test fun fractionalTravelAndBurstLimit() {
        val scroll = HpScroll(HpScrollSettings(), 0)
        val events = mutableListOf<Pair<Int, Int>>()
        fun move(x: Float, y: Float) = scroll.move(x, y, 0, 1f, 1.3f) { dx, dy -> events.add(dx to dy) }
        move(0.5f, 0f)
        move(0.5f, 0f)
        move(200f, -200f)
        move(-1f, 1f)
        assertEquals(listOf(-1 to 0, -32 to 32, 1 to -1), events)
    }
}
