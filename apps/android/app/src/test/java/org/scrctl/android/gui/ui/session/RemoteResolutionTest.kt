package org.scrctl.android.gui.ui.session

import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.scrctl.android.gui.R
import org.scrctl.android.gui.session.DisplayScreen
import org.scrctl.android.gui.session.SessionEvent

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
        assertEquals(R.string.resolution_multiple, reason(spice = true, supported = true, displays = 2))
        assertNull(reason(supported = true, displays = 2)) // VNC follows its negotiated capability.
        assertEquals(R.string.resolution_observing, reason(observing = true, spice = true, supported = true))
        assertEquals(R.string.resolution_apple, reason(apple = true))
        assertEquals(R.string.resolution_multiple, reason(displays = 2))
        assertEquals(R.string.resolution_unknown, reason(displays = 0))
        assertEquals(R.string.resolution_unknown, reason())
        assertNull(reason(supported = true))
    }

    private val current = IntSize(1280, 720)
    private val target = IntSize(1920, 1080)
    private fun layout(vararg ids: Int) = SessionEvent.DesktopLayout(
        width = 1280, height = 720,
        screens = ids.mapIndexed { index, id -> DisplayScreen(id, index * 640, 0, 640, 720, 0) },
    )

    @Test fun agentCannotOverrideAnEmptyNonPrimaryOrMultiHeadLayout() {
        val state = RemoteResolutionState(spice = true)
        val agent = SessionEvent.SpiceAgent(resize = true)
        fun block() = resolutionDisabledReason(
            connected = true, observing = false, spice = true, supported = agent.resize,
            appleRemote = false, displayCount = 0, spiceLayoutAllowed = state.spiceLayoutAllowed,
        )
        state.spiceEvent(agent)
        assertNull(block()) // No monitor announcement yet.
        for (event in listOf(layout(0, 1), layout(1), layout())) {
            state.choose(follow = true)
            state.followWindow(target, current)
            state.spiceEvent(event)
            assertNull(state.requested)
            assertFalse(state.automatic)
            state.spiceEvent(SessionEvent.Resized(1920, 1080))
            state.spiceEvent(agent)
            assertEquals(R.string.resolution_spice_layout, block())
            state.spiceEvent(layout(0))
            assertNull(block())
            assertFalse(state.automatic)
        }
        state.spiceEvent(layout(4))
        state.spiceEvent(SessionEvent.Connecting)
        state.spiceEvent(agent)
        assertNull(block())
    }

    @Test fun windowChangesDoNotResendAnInFlightOrAlreadyAcceptedSize() = runBlocking {
        val state = RemoteResolutionState(spice = true)
        val requests = mutableListOf<IntSize>()
        val next = IntSize(1921, 1080)
        state.choose(follow = true)
        assertNull(state.followTarget(IntSize.Zero, current))
        assertNull(state.followTarget(current, current))
        state.followWindow(target, current)
        state.submit(current) {
            requests += it
            assertTrue(state.busy)
            state.followWindow(next, current)
            assertEquals(target, state.requested)
            true
        }
        // The old desktop dimensions are still visible after the agent accepted the request.
        state.followWindow(target, current)
        assertNull(state.requested)
        state.followWindow(next, current)
        state.submit(current) { requests += it; true }
        assertEquals(listOf(target, next), requests)
        assertFalse(state.busy)
    }

    @Test fun refusalStopsAutoAndRequiresAnExplicitNewChoice() = runBlocking {
        val state = RemoteResolutionState(spice = true)
        state.choose(follow = true)
        state.followWindow(target, current)
        assertEquals(false, state.submit(current) { false })
        assertFalse(state.automatic)
        assertFalse(state.busy)
        state.followWindow(IntSize(1600, 900), current)
        assertNull(state.requested)
        state.choose(target)
        assertEquals(true, state.submit(current) { true })
    }

    @Test fun lossOfControlOrAgentCancelsPendingRequestsWithoutAStaleNotice() = runBlocking {
        val state = RemoteResolutionState(spice = true)
        state.choose(follow = true)
        state.followWindow(target, current)
        assertNull(state.submit(current) {
            state.spiceEvent(SessionEvent.SpiceAgent(resize = false))
            false
        })
        assertFalse(state.automatic)
        state.choose(target)
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            state.submit(current) { CompletableDeferred<Boolean>().await() }
        }
        assertTrue(state.busy)
        state.choose() // Observe mode disables the control and cancels its LaunchedEffect.
        job.cancelAndJoin()
        assertFalse(state.busy)
        assertNull(state.requested)
        assertNull(state.submit(current) { error("stale request after restoring control") })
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
