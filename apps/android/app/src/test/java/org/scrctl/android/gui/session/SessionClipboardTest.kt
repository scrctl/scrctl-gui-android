package org.scrctl.android.gui.session

import org.junit.Assert.*
import org.junit.Test

class SessionClipboardTest {
    @Test fun temporarySpiceFileCannotAutoShareOrCopyStaleText() {
        var local = "device"
        var reads = 0
        val clipboard = SessionClipboard(
            true, { reads++; local }, { local = it }, manualOnly = true, pushOnlyFallback = false,
        )
        clipboard.shared = true
        assertFalse(clipboard.shared)
        assertNull(clipboard.reply(focused = true))
        assertEquals(0, reads)
        assertFalse(clipboard.receive("unsolicited", focused = true))
        assertEquals("device", local)
        assertTrue(clipboard.receive("requested", focused = true, requested = true))
        assertEquals("requested", local)
        assertFalse(clipboard.copyLatest())
    }

    @Test fun disabledBlocksAutomaticTransfersAndAllowsManualTransfers() {
        var local = "local"
        var reads = 0
        val clipboard = SessionClipboard(false, { reads++; local }, { local = it })
        clipboard.receive("private", focused = true)
        assertNull(clipboard.reply(focused = true))
        assertEquals(0, reads)
        assertEquals("local", clipboard.localText())
        assertTrue(clipboard.copyLatest())
        assertEquals("private", local)
        clipboard.receive("fresh", focused = true, requested = true)
        assertEquals("fresh", local)
    }

    @Test fun requestReadsLocalTextOnlyWhileFocused() {
        var local = "local"
        var reads = 0
        val clipboard = SessionClipboard(true, { reads++; local }, { local = it })
        assertNull(clipboard.reply(focused = false))
        assertEquals(0, reads)
        assertEquals("local", clipboard.reply(focused = true))
        clipboard.receive("remote", focused = true)
        assertEquals("remote", local)
        assertEquals("remote", clipboard.reply(focused = true))
        assertEquals("remote", clipboard.localText())
    }

    @Test fun delayedReplyAfterFocusLossIsCachedUntilExplicitCopy() {
        for (shared in listOf(false, true)) {
            var local = "copied in another app"
            val clipboard = SessionClipboard(shared, { local }, { local = it })
            assertFalse(clipboard.receive("late reply", focused = false, requested = true))
            assertEquals("copied in another app", local)
            assertTrue(clipboard.copyLatest())
            assertEquals("late reply", local)
        }
    }

    @Test fun spiceDoesNotReflectGuestTextOrReuseTheOldAgentClipboard() {
        var local = "old"
        val clipboard = SessionClipboard(true, { local }, { local = it })
        clipboard.receive("guest", focused = true)
        assertNull(clipboard.reply(focused = true, suppressEcho = true))
        assertEquals("guest", clipboard.localText())
        local = "edited"
        assertEquals("edited", clipboard.reply(focused = true, suppressEcho = true))
        clipboard.reset()
        assertFalse(clipboard.copyLatest())
    }

    @Test fun pushOnlyCopyUsesTheLatestTextFromThisTransport() {
        var local = "unrelated"
        val clipboard = SessionClipboard(true, { local }, { local = it })
        assertFalse(clipboard.copyLatest())
        clipboard.receive("one", focused = false)
        clipboard.receive("two", focused = false)
        assertEquals("unrelated", local)
        assertTrue(clipboard.copyLatest())
        assertEquals("two", local)
        clipboard.reset()
        assertFalse(clipboard.copyLatest())
    }
}
