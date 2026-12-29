package org.scrctl.android.gui.ui.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionFrameRecoveryTest {
    @Test
    fun firstResumeFrameCanArriveBeforeTheAsyncUnpauseCompletes() {
        val recovery = SessionFrameRecovery()
        recovery.recordFrame(100)
        recovery.suspendWatching()
        recovery.refreshStarted(50_000)
        assertNull(recovery.check(now = 50_001, pathCheck = true))
        recovery.recordFrame(50_002)
        assertNull(recovery.check(now = 90_000))
    }

    @Test
    fun resumeWithoutAPictureTimesOutUnlessFileTransferStillAdvances() {
        val recovery = SessionFrameRecovery()
        recovery.refreshStarted(100)
        assertNull(recovery.check(now = 40_000))
        recovery.recordFrame(41_000)
        recovery.refreshStarted(90_000)
        assertNull(recovery.check(now = 120_000, transferProgressAt = 115_000))
        assertEquals(FrameRecoveryAction.Expired, recovery.check(now = 145_000, transferProgressAt = 115_000))
    }

    @Test
    fun staticDesktopDoesNotProbeUntilNewInputAfterQuiet() {
        val recovery = SessionFrameRecovery()
        assertNull(recovery.check(now = 1_000, pathCheck = true))
        recovery.recordFrame(2_000)
        assertNull(recovery.check(now = 3_000, inputAt = 3_000))
        assertNull(recovery.check(now = 40_000, inputAt = 3_000))
        assertEquals(FrameRecoveryAction.Probe, recovery.check(now = 41_000, inputAt = 41_000))
        recovery.recordFrame(41_100)
        assertNull(recovery.check(now = 81_000, inputAt = 41_000))
    }

    @Test
    fun aNaturallyActiveStreamGetsOneProbeWhenItGoesQuiet() {
        val recovery = SessionFrameRecovery()
        recovery.recordFrame(100)
        recovery.recordFrame(1_000)
        assertNull(recovery.check(now = 8_999))
        assertEquals(FrameRecoveryAction.Probe, recovery.check(now = 9_000))
        recovery.recordFrame(9_200)
        assertNull(recovery.check(now = 59_000))
    }

    @Test
    fun pathChangeProbesImmediatelyAndTransferBytesExtendTheDeadline() {
        val recovery = SessionFrameRecovery()
        recovery.recordFrame(1_000)
        assertEquals(FrameRecoveryAction.Probe, recovery.check(now = 2_000, pathCheck = true))
        assertNull(recovery.check(now = 31_999, pathCheck = true))
        assertNull(recovery.check(now = 32_000, transferProgressAt = 30_000))
        assertEquals(FrameRecoveryAction.Expired, recovery.check(now = 60_000, transferProgressAt = 30_000))
    }

    @Test
    fun backgroundFramesAllowAResumeProbeWithoutArmingTheQuietWatch() {
        val recovery = SessionFrameRecovery()
        recovery.recordFrame(1_000, canArm = false)
        recovery.recordFrame(2_000, canArm = false)
        assertNull(recovery.check(now = 20_000))
        assertEquals(FrameRecoveryAction.Probe, recovery.check(now = 20_001, pathCheck = true))
    }

    @Test
    fun repeatedInputAndPathCallbacksDoNotExtendTheDeadline() {
        val recovery = SessionFrameRecovery()
        recovery.recordFrame(1_000)
        assertEquals(FrameRecoveryAction.Probe, recovery.check(now = 2_000, pathCheck = true))
        assertNull(recovery.check(now = 31_999, inputAt = 31_999, pathCheck = true))
        assertEquals(FrameRecoveryAction.Expired, recovery.check(now = 32_000, pathCheck = true))
    }

    @Test
    fun suspensionCancelsProbeAndNewTransportRequiresFirstFrame() {
        val recovery = SessionFrameRecovery()
        recovery.recordFrame(1_000)
        assertEquals(FrameRecoveryAction.Probe, recovery.check(now = 2_000, pathCheck = true))
        recovery.suspendWatching()
        assertNull(recovery.check(now = 40_000))
        assertEquals(FrameRecoveryAction.Probe, recovery.check(now = 40_000, pathCheck = true))
        recovery.reset()
        assertNull(recovery.check(now = 70_000, pathCheck = true))
    }
}
