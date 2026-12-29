package org.scrctl.android.gui.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SunshineAudioPrimerTest {
    private val stereo = SpicePcmFormat(48_000, 2)

    @Test fun startsOnceAfterSixteenPacketsEvenOnLargerTracks() {
        val primer = SunshineAudioPrimer(stereo, 4800)
        repeat(15) { assertFalse(primer.shouldStart(960)) }
        assertTrue(primer.shouldStart(960))
        assertFalse(primer.shouldStart(0))
        assertFalse(primer.shouldStart(960))
    }

    @Test fun countsPartialWritesAndHonorsSmallerCapacity() {
        val primer = SunshineAudioPrimer(stereo, 360)
        assertFalse(primer.shouldStart(960))
        assertFalse(primer.shouldStart(476))
        assertTrue(primer.shouldStart(4))
    }

    @Test fun startsOnEarlyBackpressureInsteadOfWaitingForever() {
        val primer = SunshineAudioPrimer(stereo, 2880)
        assertFalse(primer.shouldStart(960))
        assertTrue(primer.shouldStart(0))
        assertFalse(primer.shouldStart(0))
    }
}
