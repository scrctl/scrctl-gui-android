package org.scrctl.android.gui.ui.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QueueDrainTimeTest {
    @Test fun estimatesAtMeasuredReadRate() {
        assertEquals(250L, queueDrainMillis(125_000, 500_000.0))
        assertEquals(1L, queueDrainMillis(1, 25_000_000.0))
        assertEquals(2_000L, queueDrainMillis(5, 2.5))
    }

    @Test fun emptyAndUnknownQueuesStayDistinct() {
        assertEquals(0L, queueDrainMillis(0, 0.0))
        assertEquals(0L, queueDrainMillis(0, null))
        assertNull(queueDrainMillis(null, 512.0))
        assertNull(queueDrainMillis(-1, 512.0))
        for (rate in listOf(null, 0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertNull(queueDrainMillis(1, rate))
        }
    }
}
