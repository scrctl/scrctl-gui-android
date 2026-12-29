package org.scrctl.android.gui.session

import org.junit.Assert.*
import org.junit.Test

class SunshineVideoStateTest {
    private val prefix = byteArrayOf(0, 0, 0, 1)
    private val short = byteArrayOf(0, 0, 1)

    @Test fun avcSkipsAudAndSeiAndNormalizesStartCodes() {
        val sps = byteArrayOf(0x67, 0x64, 0, 0, 3, 1)
        val pps = byteArrayOf(0x68, 0x21)
        val frame = prefix + byteArrayOf(9, 1) + short + sps + prefix + pps +
            short + byteArrayOf(6, 77) + short + byteArrayOf(0x65, 42)
        val csd = checkNotNull(SunshineCsd.read(frame, hevc = false))
        assertArrayEquals(prefix + sps, csd.first)
        assertArrayEquals(prefix + pps, csd.second)
    }

    @Test fun hevcBuildsOneBufferInParameterSetOrder() {
        val vps = byteArrayOf(0x40, 1, 2)
        val sps = byteArrayOf(0x42, 1, 9)
        val pps = byteArrayOf(0x44, 1, 21)
        val frame = short + sps + prefix + vps + short + pps + prefix + byteArrayOf(0x26, 1, 88)
        val csd = checkNotNull(SunshineCsd.read(frame, hevc = true))
        assertArrayEquals(prefix + vps + prefix + sps + prefix + pps, csd.first)
        assertNull(csd.second)
        assertTrue(csd.matches(checkNotNull(SunshineCsd.read(frame, true))))
    }

    @Test fun malformedOrIncompleteSetsAreNeverUsed() {
        for (count in 0..5) assertNull(SunshineCsd.read(ByteArray(count), false))
        assertNull(SunshineCsd.read(prefix + byteArrayOf(0x67, 3) + short, false))
        assertNull(SunshineCsd.read(prefix + byteArrayOf(0x67) + short + byteArrayOf(0x68, 3), false))
        assertNull(SunshineCsd.read(prefix + byteArrayOf(0x40, 1, 2), true))
    }

    @Test fun coreResumeDoesNotUnlockUntilOutputAndViceVersa() {
        val state = SunshineVideoState()
        assertFalse(state.canControl)
        assertTrue(state.output(state.submitted(1, 10uL)))
        assertTrue(state.canControl)
        state.pause(true)
        state.pause(false)
        assertFalse(state.canControl)
        assertTrue(state.output(state.submitted(2, 20uL)))
        assertTrue(state.canControl)
        state.pause(true)
        assertTrue(state.output(state.submitted(3, 30uL)))
        assertFalse(state.canControl)
        state.pause(false)
        assertTrue(state.canControl)
    }

    @Test fun networkLossDoesNotDuplicateIdrRequestsAndLocalLossIsBounded() {
        val state = SunshineVideoState()
        state.pause(true)
        assertFalse(state.requestDue(9999))
        state.pause(false)
        assertFalse(state.requestDue(10000))
        state.reset(20000)
        assertTrue(state.requestDue(20000))
        assertFalse(state.requestDue(20499))
        assertTrue(state.requestDue(20500))
        assertTrue(state.requestDue(21500))
        assertTrue(state.requestDue(23500))
        assertFalse(state.requestDue(40000))
        state.reset(50000)
        state.submitted(50000, 0uL)
        assertFalse(state.requestDue(50000))
    }

    @Test fun aQuietPictureIsNotAStalledDecoder() {
        val state = SunshineVideoState()
        state.submitted(1, 0uL)
        state.submitted(2, 0uL)
        val pts = state.submitted(3, 0uL)
        assertFalse(state.stalled(1000))
        assertTrue(state.stalled(1001))
        assertTrue(state.output(pts))
        assertFalse(state.stalled(120000))
        state.reset()
        assertFalse(state.canControl)
    }

    @Test fun staleHardwareOutputCannotResumeInputAcrossAPacketGap() {
        val state = SunshineVideoState()
        assertTrue(state.needsSync)
        val old = state.submitted(0, 150uL)
        assertFalse(state.needsSync)
        state.pause(true)
        assertTrue(state.needsSync)
        assertFalse(state.output(old))
        val recovered = state.submitted(200, 100uL)
        state.pause(false)
        assertTrue(recovered > old)
        assertFalse(state.output(old))
        assertFalse(state.canControl)
        assertTrue(state.output(recovered))
        assertTrue(state.canControl)
        state.reset(300)
        assertFalse(state.output(recovered))
        assertFalse(state.canControl)
    }

    @Test fun silentDecoderMustRenderTheFirstIdrEvenOnAStaticDesktop() {
        val state = SunshineVideoState()
        val first = state.submitted(1000, 100uL)
        assertFalse(state.stalled(2999))
        assertTrue(state.stalled(3000))
        assertTrue(state.output(first))
        state.submitted(3100, 200uL)
        assertFalse(state.stalled(100000))
    }
}
