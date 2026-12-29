package org.scrctl.android.gui.session

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.ConnectionProtocol

class SessionBackgroundTest {
    @Test fun vncResumesWithOneRefreshArmedBeforeTheNativeCommand() = runBlocking {
        val pause = VncFramePause()
        val calls = mutableListOf<String>()
        suspend fun sync(value: Boolean) = pause.sync(value, { calls += "arm" }) {
            calls += if (it) "pause" else "resume"
        }
        assertTrue(sync(false))
        repeat(2) { assertTrue(sync(true)) }
        repeat(2) { assertTrue(sync(false)) }
        assertEquals(listOf("pause", "arm", "resume"), calls)
        assertTrue(sync(true))
        pause.attached()
        assertTrue(sync(true))
        assertEquals(listOf("pause", "arm", "resume", "pause", "pause"), calls)
    }

    @Test fun vncTimesOutAndStillResumesACommandThatMayHaveReachedTheServer() = runBlocking {
        val pause = VncFramePause(timeoutMs = 25)
        assertFalse(pause.sync(true, { fail() }) { awaitCancellation() })
        var resumed = false
        assertTrue(pause.sync(false, {}) { resumed = !it })
        assertTrue(resumed)
        assertTrue(pause.sync(true, { fail() }) {})
        assertFalse(pause.sync(false, {}) { error("Server disconnected") })
    }

    @Test fun closingVncCancelsThePauseWithoutTriggeringRecovery() = runBlocking {
        val pause = VncFramePause()
        val sent = CompletableDeferred<Unit>()
        val wait = launch {
            pause.sync(true, { fail() }) {
                sent.complete(Unit)
                awaitCancellation()
            }
            fail("A cancelled pause must not trigger a reconnect")
        }
        sent.await()
        wait.cancelAndJoin()
    }

    @Test fun onlyPixelPauseIsSafeDuringTransfersAndImportedViewerTicketsStayOpen() {
        for (busy in listOf(true, false)) {
            for (policy in BackgroundPolicy.entries) {
                assertFalse(policy.shouldPause(visible = true, transferring = busy))
            }
            assertTrue(BackgroundPolicy.PauseUpdates.shouldPause(false, busy))
            assertEquals(!busy, BackgroundPolicy.ReleaseTransport.shouldPause(false, busy))
            assertFalse(BackgroundPolicy.KeepTransport.shouldPause(false, busy))
        }
    }

    @Test fun returnWaitsForCleanupAndNeverStartsASecondStream() = runBlocking {
        val owner = Job()
        var stopped = 0
        var opened = 0
        val lifecycle = VideoBackground(this, { stopped++; owner }, { opened++ })
        repeat(2) { lifecycle.update(visible = false, busy = false) }
        assertEquals(1, stopped)
        repeat(2) { lifecycle.update(visible = true, busy = false) }
        yield()
        assertEquals(0, opened)
        owner.complete()
        yield()
        assertEquals(1, opened)
        lifecycle.update(true, false)
        yield()
        assertEquals(1, opened)
    }

    @Test fun returningToBackgroundDuringCleanupDefersRestartUntilVisible() = runBlocking {
        val owner = Job()
        var starts = 0
        val lifecycle = VideoBackground(this, { owner }, { starts++ })
        lifecycle.update(false, false)
        lifecycle.update(true, false)
        yield()
        lifecycle.update(false, false)
        owner.complete()
        yield()
        assertEquals(0, starts)
        lifecycle.update(true, false)
        yield()
        assertEquals(1, starts)
    }

    @Test fun transferCompletionWhileHiddenStopsOnceAndClosingCancelsAnyRestart() = runBlocking {
        val owner = Job()
        var stops = 0
        val lifecycle = VideoBackground(this, { stops++; owner }, { fail("Closed session reconnected") })
        lifecycle.update(false, true)
        assertTrue(lifecycle.transferring)
        assertEquals(0, stops)
        lifecycle.update(false, false)
        assertEquals(1, stops)
        lifecycle.update(true, false)
        lifecycle.close()
        owner.complete()
        lifecycle.update(true, false)
        yield()
    }

    @Test fun authorizingAPinDoesNotRestartThePickerOrLaunchWhileHidden() = runBlocking {
        val opened = CompletableDeferred<Unit>()
        val lifecycle = VideoBackground(this, { null }, { fail("Second PIN requested") })
        lifecycle.update(false, false)
        val worker = launch {
            lifecycle.awaitForeground()
            opened.complete(Unit)
        }
        yield()
        assertFalse(opened.isCompleted)
        lifecycle.update(true, false)
        worker.join()
        assertTrue(opened.isCompleted)
    }

    private val hp = Connection(
        id = "hp", name = "Mac", host = "192.168.1.3", username = "tester",
        protocol = ConnectionProtocol.MacHighPerformance, tunnelId = "route", hpTunnelRevision = "original",
    )

    @Test fun temporaryHpLoginIsBoundToTheSameProfileAndRoute() {
        val access = ResumeTarget(hp.copy(hpPassword = "temporary"), hp, "original")
        assertTrue(access.matches(hp.copy(name = "new name", lastConnectedAt = 100), "original"))
        assertFalse(access.matches(hp, "replacement"))
        assertFalse(access.matches(hp, null))
        assertFalse(access.matches(hp.copy(username = "other"), "original"))
        assertFalse(access.matches(hp.copy(hpPassword = "new login"), "original"))
        assertFalse(access.matches(hp.copy(host = "192.168.1.4"), "original"))
        assertFalse(access.matches(hp.copy(wireGuardConfig = "inline"), "original"))
        assertFalse(access.matches(null, "original"))
    }

    @Test fun savingALoginDoesNotPermitReuseAfterRevocation() {
        val authorized = hp.copy(hpPassword = "temporary")
        val access = ResumeTarget(authorized, hp, "original")
        access.loginSaved()
        assertTrue(access.matches(authorized, "original"))
        assertFalse(access.matches(hp, "original"))
    }

    @Test fun spiceAndProxmoxMustStillMatchTheirOriginalTrustAndAccount() {
        val tls = Connection(name = "VM", host = "desk", protocol = ConnectionProtocol.SpiceTls,
            spiceCaPem = "original", vncPassword = "ticket")
        val spice = ResumeTarget(tls, tls, null)
        assertTrue(spice.matches(tls, null))
        assertFalse(spice.matches(tls.copy(spiceCaPem = "new"), null))
        assertFalse(spice.matches(tls.copy(vncPassword = ""), null))
        assertFalse(spice.matches(tls.copy(tunnelId = "different"), null))
        val vm = tls.copy(protocol = ConnectionProtocol.Proxmox, proxmoxVmId = 42,
            username = "user@pam", proxmoxFingerprint = "old", proxmoxPassword = "login")
        val proxmox = ResumeTarget(vm, vm, null)
        assertTrue(proxmox.matches(vm, null))
        assertFalse(proxmox.matches(vm.copy(proxmoxVmId = 43), null))
        assertFalse(proxmox.matches(vm.copy(proxmoxFingerprint = "new"), null))
        assertFalse(proxmox.matches(vm.copy(username = "user@other"), null))
        assertFalse(proxmox.matches(vm.copy(proxmoxPassword = ""), null))
    }
}
