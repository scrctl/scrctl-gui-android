package org.scrctl.android.gui.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class VulkanOutputTest {
    @Test fun softwarePreferenceOrUnavailableDeviceNeverCreatesAPresenter() {
        for (spice in listOf(true, false)) {
            val output = VulkanOutput(enabled = false, spice = spice)
            assertNull(output.presenter)
            assertNull(output.decoder)
            assertFalse(output.usesTexture(null))
        }
    }

    @Test fun spiceUsesOnlyBgraAndKeepsBitmapThroughLocalScreenSwitches() {
        val output = VulkanOutput(enabled = true, spice = true)
        val screen = DisplayScreen(1, 1280, 0, 1280, 720, 0)
        val presenter = checkNotNull(output.presenter)
        assertTrue(output.bgraOnly)
        repeat(2) {
            assertTrue(output.usesTexture(null))
            assertNull(output.decoder)
            assertFalse(output.usesTexture(screen))
            presenter.stop()
            assertNull(presenter.submission.value)
            assertNull(output.decoder)
        }
    }

    @Test fun rfbRetainsItsDecoderAcrossSurfaceReplacements() {
        val output = VulkanOutput(enabled = true, spice = false)
        assertNotNull(output.presenter)
        assertSame(output.presenter, output.decoder)
        assertTrue(output.usesTexture(null))
        assertFalse(output.bgraOnly)
    }
}
