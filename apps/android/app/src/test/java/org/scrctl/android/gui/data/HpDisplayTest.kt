package org.scrctl.android.gui.data

import org.junit.Assert.*
import org.junit.Test

class HpDisplayTest {
    @Test fun keepsExistingPresetsAndCustomPoints() {
        for (mode in listOf("720p","1080p","4k","fit","fit@2","1080p@2","941x601@2")) {
            assertEquals(mode, HpDisplay.parse(mode)?.encode())
        }
        for (invalid in listOf("4k@2","0x640","fit@3","400x9999","640x401","-640x480","123456789x600"))
            assertNull(HpDisplay.parse(invalid))
    }

    @Test fun narrowPhoneKeepsUsableLogicalWidth() {
        val display = checkNotNull(HpDisplay.parse("fit@2")).resolve(1080, 2304)
        assertEquals(600, display.width)
        assertEquals(1280, display.height)
    }

    @Test fun rotationKeepsScaleAndAlignedVideo() {
        for (scale in 1..2) {
            val fit = checkNotNull(HpDisplay.parse("fit@$scale"))
            val portrait = fit.resolve(1440,3078)
            val landscape = fit.resolve(3078,1440)
            assertEquals(portrait.width, landscape.height)
            assertEquals(portrait.height, landscape.width)
            assertEquals(0, portrait.width * scale % 16)
            assertEquals(if (scale == 2) 2560 else 2160, portrait.height * scale)
        }
    }
}
