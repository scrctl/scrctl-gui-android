package org.scrctl.android.gui.ui.session

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteResolutionTest {
    @Test
    fun limitsFollowCore() {
        assertTrue(validDesktopSize(320, 200))
        assertTrue(validDesktopSize(3840, 2160))
        assertTrue(validDesktopSize(8192, 2048))
        assertFalse(validDesktopSize(8192, 2049))
        assertFalse(validDesktopSize(8193, 480))
        assertFalse(validDesktopSize(1280, 0))
        assertFalse(validDesktopSize(Int.MAX_VALUE, Int.MAX_VALUE))
    }

    @Test
    fun keepCancelsAutoAndPendingSize() {
        val state = RemoteResolutionState()
        assertFalse(state.automatic)
        state.choose(follow = true)
        assertTrue(state.automatic)
        state.choose(IntSize(1280, 720))
        assertFalse(state.automatic)
        assertEquals(IntSize(1280, 720), state.requested)
        state.choose()
        assertNull(state.requested)
    }
}
