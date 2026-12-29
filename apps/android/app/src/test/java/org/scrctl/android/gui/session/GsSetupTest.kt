package org.scrctl.android.gui.session

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.scrctl.android.gui.data.SunshineApp
import org.scrctl.android.gui.data.SunshineApps
import org.scrctl.android.gui.data.SunshineProfile
import org.scrctl.android.gui.ui.library.parseQuickSunshine
import uniffi.rfb_ffi.GsHostInterface

class GsSetupTest {
    private val host = checkNotNull(parseQuickSunshine("desk.local:48000"))
    private val apps = listOf(SunshineApp(11u, "Work"), SunshineApp(21u, "Game"))
    private val choose = GsChoice.Start(21u, hevc = true)

    @Test fun backgroundResumeRequiresTheSamePairingAndRunningApp() {
        val envelope = byteArrayOf(5, 4, 3)
        val resume = GsResumeChoice(choose, envelope)
        assertEquals(choose, resume.restore(envelope.copyOf(), 21u))
        assertEquals(null, resume.restore(envelope, 0u))
        assertEquals(null, resume.restore(envelope, 11u))
        assertEquals(null, resume.restore(byteArrayOf(1, 2, 3), 21u))
        assertEquals(null, resume.restore(null, 21u))
    }

    @Test fun explicitChoicePreservesOnlyNegotiatedCapabilitiesAndViewMode() {
        val key = byteArrayOf(1, 2, 3)
        val config = choose.config(host, key, SunshineApps(0u, apps), hevcAvailable = false, observing = true)
        key.fill(0)
        assertArrayEquals(byteArrayOf(1, 2, 3), config.identity)
        assertEquals("desk.local:48000", config.address)
        assertEquals(21u, config.appId)
        assertFalse(config.resume)
        assertFalse(config.preferHevc)
        assertTrue(config.viewOnly && config.audio)
        assertEquals(listOf(1920u, 1080u, 60u, 20000u), listOf(config.width, config.height, config.fps, config.bitrateKbps))
    }

    @Test fun onlyTheCurrentAppCanBeResumedAndOnlyOnADirectRoute() {
        val source = host.copy(sunshineProfile = SunshineProfile.Hd, sunshineAudio = false)
        val running = SunshineApps(21u, apps)
        val key = byteArrayOf(9)
        val config = choose.config(source, key, running, hevcAvailable = true, observing = false)
        assertTrue(config.resume && config.preferHevc)
        assertFalse(config.viewOnly || config.audio)
        assertEquals(listOf(1280u, 720u, 30u), listOf(config.width, config.height, config.fps))
        assertThrows(IllegalArgumentException::class.java) {
            choose.config(source, key, SunshineApps(11u, apps), true, false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            choose.config(source.copy(tunnelId = "selected"), key, running, true, false)
        }
    }

    @Test fun cancellationUnblocksNativePairBeforeWaitingForTheWorker() = runBlocking {
        val pending = CompletableDeferred<Unit>()
        val unblock = CountDownLatch(1)
        var interrupted = false
        val fixture = object : GsHostInterface {
            override fun cancel() = unblock.countDown()
            override fun newPin() = "0123"
            override fun catalog(identity: ByteArray) = error("Unexpected catalog")
            override fun pair(pin: String): ByteArray {
                pending.complete(Unit)
                interrupted = unblock.await(3, TimeUnit.SECONDS)
                return byteArrayOf()
            }
        }
        val task = launch { fixture.callHost { pair(newPin()) } }
        withTimeout(5_000) {
            pending.await()
            task.cancelAndJoin()
        }
        assertTrue(interrupted)
    }
}
