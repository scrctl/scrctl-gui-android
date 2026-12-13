package org.scrctl.android.gui.session

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewportSubscriptionTest {
    private val desktop = PixelBounds(0, 0, 3840, 2160)
    private val visible = PixelBounds(960, 480, 2240, 1200)

    @Test fun zoomPanAndFitUsePaddedRegionsWithHysteresis() {
        val crop = subscriptionFor(visible, desktop, desktop)
        assertEquals(PixelBounds(640, 288, 2560, 1392), crop)
        assertEquals(crop, subscriptionFor(PixelBounds(1060, 480, 2340, 1200), desktop, crop))
        val moved = subscriptionFor(PixelBounds(1260, 480, 2540, 1200), desktop, crop)
        assertTrue(moved.left > crop.left)
        assertEquals(desktop, subscriptionFor(desktop, desktop, moved))
        assertTrue(subscriptionFor(PixelBounds(1440, 720, 1760, 960), desktop, moved).width < moved.width)
    }

    @Test fun switchingToRebasedScreenAndBackDoesNotReuseDesktopOffsets() {
        val single = PixelBounds(0, 0, 1920, 1080)
        assertEquals(single, subscriptionFor(visible, single, desktop))
        val corner = PixelBounds(0, 0, 480, 240)
        val small = subscriptionFor(corner, single, desktop)
        assertEquals(PixelBounds(0, 0, 608, 304), small)
        assertEquals(desktop, subscriptionFor(desktop, desktop, small))
    }

    @Test fun localReuseRequiresMatchingScaleAndCoverage() {
        val local = PixelBounds(860, 380, 2340, 1300)
        assertTrue(canRetainCrop(local, visible, local, true))
        assertFalse(canRetainCrop(local, visible, local, false))
        assertFalse(canRetainCrop(local, desktop, desktop, true))
        assertFalse(canRetainCrop(desktop, visible, local, true))
    }

    @Test fun cropsCoverOddEdgesAndStayInsideActiveDisplay() {
        val random = Random(245)
        repeat(5000) {
            val w = random.nextInt(1, 65536)
            val h = random.nextInt(1, 65536)
            val display = PixelBounds(0, 0, w, h)
            val x = random.nextInt(w)
            val y = random.nextInt(h)
            val region = PixelBounds(x, y, random.nextInt(x + 1, w + 1), random.nextInt(y + 1, h + 1))
            val next = subscriptionFor(region, display, desktop)
            assertTrue(region.isCoveredBy(next) && next.isCoveredBy(display))
            val scale = random.nextInt(1, 17)
            val range = cropAxis(x, region.right, w, 64, scale)
            assertEquals(0, range.first % scale)
            assertTrue(range.first >= 0 && range.first <= x && range.last < w && range.last >= region.right - 1)
        }
    }
}
