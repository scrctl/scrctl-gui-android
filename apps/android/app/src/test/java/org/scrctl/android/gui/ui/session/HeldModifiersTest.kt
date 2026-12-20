package org.scrctl.android.gui.ui.session

import org.junit.Assert.assertEquals
import org.junit.Test

class HeldModifiersTest {
    private val events = mutableListOf<Pair<Int, Boolean>>()
    private val held = HeldModifiers { key, down -> events += key to down }

    private fun tap(flag: Int, at: Long) {
        held.start(flag, at, 300)
        held.finish(flag, at + 30, true)
    }

    @Test fun downIsImmediateAndOneShotReleasesInReverseOrder() {
        held.start(1, 0, 300)
        assertEquals(listOf(KEY_CONTROL to true), events)
        held.finish(1, 20, true)
        tap(4, 60)
        held.consume()
        held.clear()
        assertEquals(listOf(KEY_CONTROL to true, KEY_SHIFT to true, KEY_SHIFT to false, KEY_CONTROL to false), events)
    }

    @Test fun doubleTapDoesNotSendDuplicateDownAndUnlocksOnce() {
        tap(2, 0)
        tap(2, 180)
        repeat(3) { held.consume() }
        assertEquals(2, held.locked)
        assertEquals(listOf(KEY_ALT to true), events)
        tap(2, 260)
        assertEquals(listOf(KEY_ALT to true, KEY_ALT to false), events)
    }

    @Test fun heldKeyReleasesOnLiftEvenIfSecondFingerIsFast() {
        held.start(8, 0, 300)
        held.consume()
        assertEquals(8, held.active)
        held.finish(8, 120, true)
        assertEquals(0, held.active)
        assertEquals(listOf(KEY_SUPER to true, KEY_SUPER to false), events)
    }

    @Test fun cancelAndBackgroundCannotRearmKeys() {
        held.start(1, 0, 300)
        held.finish(1, 650, false)
        tap(4, 700)
        tap(4, 800)
        held.start(8, 900, 300)
        held.clear()
        held.finish(8, 950, true)
        assertEquals(0, held.active)
        assertEquals(0, held.locked)
        assertEquals(6, events.size)
    }
}
