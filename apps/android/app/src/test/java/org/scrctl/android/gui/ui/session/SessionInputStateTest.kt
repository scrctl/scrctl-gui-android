package org.scrctl.android.gui.ui.session

import org.junit.Assert.*
import org.junit.Test

class SessionInputStateTest {
    @Test fun immediateRecoveryCannotContinueTheOldDrag() {
        val initial = SessionInputState()
        val paused = initial.suspendInput(true)
        assertTrue(paused.suspended)
        assertSame(paused, paused.suspendInput(true))
        val resumed = paused.suspendInput(false)
        assertFalse(resumed.suspended)
        assertNotEquals(initial.generation, resumed.generation)
        assertSame(resumed, resumed.suspendInput(false))
        assertTrue(paused.invalidate().suspended)
        assertNotEquals(resumed.generation, resumed.invalidate().generation)
    }
}
