package org.scrctl.android.gui.ui.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubmissionIntervalsTest {
    private val intervals = SubmissionIntervals()

    @Test fun usesExactThresholdsAndExcludesIdleTime() {
        intervals.observe(0, 0L, true)
        assertNull(intervals.takeWindow())
        intervals.observe(1, 100_000_000L, true)
        intervals.observe(2, 200_000_001L, true)
        intervals.observe(3, 700_000_001L, true)
        intervals.observe(4, 1_200_000_002L, true)
        assertEquals(SubmissionIntervals.Window(500.0, 2), intervals.takeWindow())
    }

    @Test fun repeatedRemoteImageExtendsTheGapBetweenDistinctImages() {
        intervals.observe(0, 0L, true)
        intervals.observe(1, 50_000_000L, false)
        assertNull(intervals.takeWindow())
        intervals.observe(2, 150_000_000L, true)
        assertEquals(SubmissionIntervals.Window(150.0, 1), intervals.takeWindow())
    }

    @Test fun localRedrawsAndMissingSamplesBreakContinuity() {
        intervals.observe(0, 0L, true)
        intervals.observe(1, 140_000_000L, null)
        intervals.observe(2, 280_000_000L, true)
        // The sampler was busy on submission 3.
        intervals.observe(4, 440_000_000L, true)
        assertNull(intervals.takeWindow())
        intervals.observe(5, 456_500_000L, true)
        assertEquals(SubmissionIntervals.Window(16.5, 0), intervals.takeWindow())
    }

    @Test fun carriesOnlyTheBaselineAcrossWindows() {
        intervals.observe(0, 0L, true)
        intervals.observe(1, 150_000_000L, true)
        assertEquals(SubmissionIntervals.Window(150.0, 1), intervals.takeWindow())
        assertNull(intervals.takeWindow())
        intervals.observe(2, 190_000_000L, true)
        assertEquals(SubmissionIntervals.Window(40.0, 0), intervals.takeWindow())
        intervals.observe(3, 2_000_000_000L, true)
        assertNull(intervals.takeWindow())
        intervals.observe(4, 2_030_000_000L, true)
        assertEquals(SubmissionIntervals.Window(30.0, 0), intervals.takeWindow())
    }
}
