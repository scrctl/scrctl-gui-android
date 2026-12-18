package org.scrctl.android.gui.ui.session

import org.junit.Assert.*
import org.junit.Test

class TrafficRateTest {
    @Test fun ratesUseElapsedTimeAndIgnoreResets() {
        assertNull(trafficRate(9, null, 1000))
        assertNull(trafficRate(1, 9, 1000))
        assertNull(trafficRate(9, 9, 0))
        assertEquals(0L, trafficRate(9, 9, 500))
        assertEquals(2048L, trafficRate(3082, 10, 1500))
    }
}
