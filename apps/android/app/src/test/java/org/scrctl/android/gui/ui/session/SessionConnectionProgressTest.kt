package org.scrctl.android.gui.ui.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.scrctl.android.gui.ui.session.SessionConnectionProgress.Stage

class SessionConnectionProgressTest {
    @Test fun elapsedTimeAloneNeverAdvancesTheConnection() {
        val progress = SessionConnectionProgress(guest = false, now = 1_000)
        assertEquals(125L, progress.waiting?.seconds(126_500))
        assertEquals(Stage.Connecting, progress.waiting?.stage)
        progress.failed(126_500)
        assertEquals(SessionConnectionProgress.LastWait(Stage.Connecting, 125), progress.lastWait)
        assertNull(progress.waiting)
    }

    @Test fun firstFrameTimeoutRetainsOnlyTimeSinceHandshake() {
        val progress = SessionConnectionProgress(guest = true, now = 0)
        assertEquals(Stage.RequestingPermission, progress.waiting?.stage)
        progress.connected(12_000)
        assertEquals(1L, progress.waiting?.seconds(13_900))
        progress.failed(57_000)
        assertEquals(SessionConnectionProgress.LastWait(Stage.FirstFrame, 45), progress.lastWait)
        progress.start(guest = false, now = 70_000)
        assertNull(progress.lastWait)
        assertEquals(0L, progress.waiting?.seconds(70_100))
    }

    @Test fun establishedSessionDisconnectDoesNotReportAFirstFrameTimeout() {
        val progress = SessionConnectionProgress(guest = false, now = 100)
        progress.connected(500)
        progress.receivedRemoteFrame()
        assertNull(progress.waiting)
        progress.failed(50_000)
        assertNull(progress.lastWait)
    }
}
