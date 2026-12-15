package org.scrctl.android.gui.ui.session

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.scrctl.android.gui.R

class RemoteResolutionTest {
    @Test
    fun availabilityUsesNegotiatedSupportAndSessionState() {
        fun reason(
            connected: Boolean = true, observing: Boolean = false, spice: Boolean = false,
            supported: Boolean = false, apple: Boolean = false, displays: Int = 1,
        ) = resolutionDisabledReason(connected, observing, spice, supported, apple, displays)

        assertEquals(R.string.resolution_offline, reason(connected = false, supported = true))
        assertEquals(R.string.resolution_observing, reason(observing = true, supported = true))
        assertEquals(R.string.resolution_spice, reason(spice = true))
        assertNull(reason(spice = true, supported = true))
        assertEquals(R.string.resolution_observing, reason(observing = true, spice = true, supported = true))
        assertEquals(R.string.resolution_apple, reason(apple = true))
        assertEquals(R.string.resolution_multiple, reason(displays = 2))
        assertEquals(R.string.resolution_unknown, reason(displays = 0))
        assertEquals(R.string.resolution_unknown, reason())
        assertNull(reason(supported = true))
    }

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
