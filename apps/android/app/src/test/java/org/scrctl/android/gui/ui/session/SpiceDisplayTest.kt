package org.scrctl.android.gui.ui.session

import androidx.compose.ui.unit.IntOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.scrctl.android.gui.session.DisplayScreen

class SpiceDisplayTest {
    private val first = DisplayScreen(0, 0, 0, 1200, 900, 0)
    private val second = DisplayScreen(1, 1200, 100, 800, 600, 0)

    @Test fun mapsLocalAndDesktopPositionsWithoutCrossingDisplayEdges() {
        val screens = listOf(first, second)
        assertEquals(screens, screens.spiceDisplays(2000, 900))
        assertEquals(IntOffset(1200, 100), second.desktopPointer(-1, -1))
        assertEquals(IntOffset(1999, 699), second.desktopPointer(900, 700))
        assertEquals(IntOffset(15, 20), second.desktopPointer(15, 20) - second.origin)
        assertEquals(IntOffset(-1, 0), IntOffset(1199, 100) - second.origin)
    }

    @Test fun staleOrAmbiguousLayoutsFallBackToFullDesktop() {
        assertTrue(listOf(first).spiceDisplays(1200, 900).isEmpty())
        for (bad in listOf(
            second.copy(id = first.id), second.copy(x = -1), second.copy(y = 301),
            second.copy(width = 0), second.copy(x = Int.MAX_VALUE),
        )) {
            assertTrue(listOf(first, bad).spiceDisplays(2000, 900).isEmpty())
        }
    }
}
