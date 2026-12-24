package org.scrctl.android.gui.session

import org.junit.Assert.*
import org.junit.Test

class HpVideoRecoveryTest {
    private val r = HpVideoRecovery()
    private var requests = 0

    private fun tick(now: Long, lost: Boolean = false, video: Boolean = false, incomplete: Boolean = true) {
        r.feedback(now, incomplete, lost, video) { requests++; true }
    }

    @Test fun rapidChangesAndStaticDesktopDoNotRequest() {
        tick(0)
        repeat(5000) {
            val now = it * 16L
            r.submitted(now)
            assertFalse(r.output(now + 8, now, null))
            tick(now + 8, video = true, incomplete = false)
        }
        r.submitted(80000)
        assertFalse(r.stalled(200000))
        tick(200000, incomplete = false)
        assertEquals(0, requests)
    }

    @Test fun shortReorderingDoesNotTriggerRecovery() {
        repeat(15) { assertFalse(r.output(it * 100L, it + 2L, 1L)) }
        assertFalse(r.output(2000, 1, null))
        repeat(100) { assertFalse(r.output(2100L + it, 100L + it, 90L)) }
    }

    @Test fun sameReferenceMustBeOvertakenAndRateLimited() {
        repeat(15) { assertFalse(r.output(it * 50L, it + 2L, 1L)) }
        assertTrue(r.output(750, 17, 1))
        r.resetDecoder()
        repeat(60) { assertFalse(r.output(800 + it * 50L, it + 19L, 18L)) }
    }

    @Test fun stalledRequiresMultipleInputsAndNoOutput() {
        repeat(3) { r.submitted(it * 15L) }
        assertFalse(r.stalled(999))
        assertTrue(r.stalled(1000))
        r.output(1001, 10, null)
        assertFalse(r.stalled(4000))
    }

    @Test fun silentStartupOnlyRequestsOnce() {
        tick(0)
        tick(999)
        assertEquals(0, requests)
        repeat(300) { tick(1000 + it * 100L) }
        assertEquals(1, requests)
    }

    @Test fun lossBacksOffAndStopsOnRecovery() {
        repeat(15000) { tick(it.toLong(), lost = true, video = true) }
        assertEquals(5, requests)
        tick(15000, incomplete = false)
        tick(30000, incomplete = false)
        assertEquals(5, requests)
        r.refreshSent(30001)
        tick(30001, lost = true)
        tick(38000, lost = true)
        assertEquals(5, requests)
        tick(38001, lost = true, video = true)
        assertEquals(6, requests)
    }

    @Test fun rejectedSubmissionDoesNotSpendBudget() {
        r.feedback(0, true, true, true) { false }
        tick(74, lost = true)
        assertEquals(0, requests)
        tick(75, lost = true)
        assertEquals(1, requests)
    }
}
