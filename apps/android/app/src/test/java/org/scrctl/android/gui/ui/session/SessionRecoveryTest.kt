package org.scrctl.android.gui.ui.session

import org.junit.Assert.*
import org.junit.Test

class SessionRecoveryTest {
    @Test fun repeatedDropsExhaustBudgetUntilManualRetryOrStableConnection() {
        val recovery = SessionRecovery()
        listOf(1000L, 2000L, 4000L).forEach { delay ->
            recovery.failed("Network", retryable = true)
            assertEquals(delay, recovery.nextDelayMillis)
            assertTrue(recovery.takeRetry(manual = false))
            assertFalse(recovery.takeRetry(manual = true))
        }
        recovery.failed("Network", retryable = true)
        assertNull(recovery.nextDelayMillis)
        assertFalse(recovery.takeRetry(manual = false))
        assertTrue(recovery.takeRetry(manual = true))
        recovery.failed("Network", retryable = true)
        assertEquals(1000L, recovery.nextDelayMillis)
        assertTrue(recovery.takeRetry(manual = false))
        recovery.stable()
        recovery.failed("Network", retryable = true)
        assertEquals(1000L, recovery.nextDelayMillis)
    }

    @Test fun rejectedTicketsNeedReplacementButTransportFailuresCanRetry() {
        val recovery = SessionRecovery()
        recovery.failed("Closed", retryable = true)
        assertTrue(recovery.takeRetry(manual = false))
        recovery.failed("Ticket", retryable = true, ticketRejected = true)
        assertNull(recovery.nextDelayMillis)
        assertFalse(recovery.takeRetry(manual = false))
        assertFalse(recovery.takeRetry(manual = true))
    }

    @Test fun importedFileKeepsTheOriginalFailureAndCannotRetryEvenAfterStablePlayback() {
        for (reason in listOf("Network", "Server closed", "TLS", "Ticket rejected")) {
            val recovery = SessionRecovery(singleUseViewer = true)
            recovery.stable()
            recovery.failed(reason, retryable = reason != "TLS", ticketRejected = reason == "Ticket rejected")
            recovery.failed("Disconnected", retryable = true)
            assertEquals(reason, recovery.failure?.message)
            assertFalse(checkNotNull(recovery.failure).canReconnect)
            assertNull(recovery.nextDelayMillis)
            assertFalse(recovery.takeRetry(manual = false))
            assertFalse(recovery.takeRetry(manual = true))
        }
    }

    @Test fun savedPveCardsCanRequestFreshConsoleTickets() {
        val recovery = SessionRecovery()
        recovery.failed("Network", retryable = true)
        assertEquals(1000L, recovery.nextDelayMillis)
        assertTrue(recovery.takeRetry(manual = false))
        recovery.failed("Console rejected", retryable = false)
        assertNull(recovery.nextDelayMillis)
        assertTrue(recovery.takeRetry(manual = true))
    }

    @Test fun setupErrorsRequireExplicitRetry() {
        val recovery = SessionRecovery()
        recovery.failed("Tunnel settings", retryable = false)
        assertNull(recovery.nextDelayMillis)
        assertFalse(recovery.takeRetry(manual = false))
        assertTrue(recovery.takeRetry(manual = true))
    }
}
