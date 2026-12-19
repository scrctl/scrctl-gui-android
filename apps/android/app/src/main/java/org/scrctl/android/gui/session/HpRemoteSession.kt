package org.scrctl.android.gui.session

import android.content.Context
import android.view.Surface
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.*
import uniffi.rfb_ffi.HpSession

/** Main-thread owner. Only the media pump runs off main. No separate HP screen. */
internal class HpRemoteSession(
    private val context: Context,
    private val target: Connection,
    private var observing: Boolean,
) : RemoteSession {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val output = MutableStateFlow<Surface?>(null)
    private val channel = Channel<SessionEvent>(Channel.UNLIMITED)
    override val events = channel.receiveAsFlow()
    private var worker: Job? = null
    private var current: HpSession? = null
    private var ready = false
    private val refresh = java.util.concurrent.atomic.AtomicBoolean()

    private val textureUpdates = java.util.concurrent.atomic.AtomicLong()

    fun textureUpdated() {
        if (org.scrctl.android.gui.BuildConfig.DEBUG) textureUpdates.incrementAndGet()
    }

    fun refreshPicture() {
        if (current != null) refresh.set(true)
    }
    private var size = target.hpSize
    private val width get() = when (size) { "4k" -> 3840; "720p" -> 1280; else -> 1920 }
    private val height get() = width * 9 / 16
    private val store = ConnectionStore.shared(context)
    private val keys = HpKeys()
    private var buttons = 0

    fun setSurface(next: Surface?) {
        val old = output.value
        if (old === next) return
        output.value = next
        if (old != null) {
            if (worker?.isActive == true) interrupt()
            old.release()
        }
    }

    private fun post(event: SessionEvent) { channel.trySend(event) }

    fun interrupt() {
        if (worker?.isActive != true) return
        stop()
        post(SessionEvent.Failed(context.getString(R.string.session_status_disconnected)))
    }

    private fun stop() {
        releaseHeldInput()
        ready = false
        current?.disconnect()
        worker?.cancel()
    }

    override suspend fun connect(macSessionChoice: MacSessionChoice?) {
        check(macSessionChoice == null)
        if (worker?.isActive == true || !scope.isActive) return
        post(SessionEvent.Connecting)
        val tunnel = store.tunnels.value.singleOrNull {
            it.id == target.tunnelId && it.revision == target.hpTunnelRevision && target.protocol.accepts(it.kind)
        }
        if (target.hasInlineTunnel || !privateMacAddress(target.host) || target.port != 5900 ||
            size !in listOf("720p", "1080p", "4k") || (target.tunnelId != null && tunnel == null)) {
            post(SessionEvent.Failed(context.getString(R.string.hp_stale)))
            return
        }
        if (!validHpField(target.username) || !validHpField(target.hpPassword)) {
            post(SessionEvent.Failed("", CredentialChallenge.MissingPassword))
            return
        }
        worker = scope.launch {
            var stage = HpStage.Surface
            var first = true
            try {
                val surface = withTimeoutOrNull(5000) { output.filterNotNull().first() }
                    ?: throw HpFailure(stage)
                stage = HpStage.Tunnel
                val route = tunnel?.openRoute(context)
                try {
                    ensureActive()
                    check((route == null) == (target.tunnelId == null))
                    check(tunnel == null || store.tunnels.value.contains(tunnel))
                    stage = HpStage.Login
                    val session = HpSession.openVia(target.host, size, target.username, target.hpPassword, route)
                    refresh.set(false)
                    current = session
                    try {
                        withContext(Dispatchers.IO) {
                            val probe = if (org.scrctl.android.gui.BuildConfig.DEBUG && width == 1920)
                                HpDecoderProbe(java.io.File(context.cacheDir, "hp-test-software"), textureUpdates)
                            else null
                            session.renderHp(surface, width, height, refresh, probe) { shown ->
                                withContext(Dispatchers.Main.immediate) {
                                    ensureActive()
                                    if (!shown) releaseHeldInput()
                                    ready = shown
                                    if (shown && first) {
                                        first = false
                                        post(SessionEvent.Connected(width, height, false, true, false, false))
                                        post(SessionEvent.Frame(1L, null, SessionEvent.Viewport(0, 0, width, height, 1)))
                                    }
                                }
                            }
                        }
                        throw HpFailure(HpStage.Closed)
                    } finally {
                        ready = false
                        current = null
                        session.disconnect()
                        session.destroy()
                    }
                } finally {
                    route?.destroy()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                val failure = error as? HpFailure ?: HpFailure(stage)
                post(SessionEvent.Failed(failure.description(context, size),
                    hpFallback = failure.offer1080(size), hpReenter = failure.stage == HpStage.Login))
            }
        }
    }

    fun use1080() { size = "1080p" }

    override suspend fun reconnect() {
        stop()
        worker?.join()
        connect()
    }

    override suspend fun disconnect() {
        stop()
        worker?.join()
    }

    override fun close() {
        stop()
        scope.cancel()
        channel.close()
        setSurface(null)
    }

    override fun setObserveMode(enabled: Boolean) {
        if (enabled) releaseHeldInput()
        observing = enabled
    }

    override fun trafficBytes() = current?.trafficTotals()?.let { it.received.toLong() to it.sent.toLong() }

    fun pasteCommit(text: String): Boolean {
        val record = hpPasteRecord(text) ?: return false
        return ready && !observing && buttons == 0 && current?.submit(record) == true
    }

    private fun input(record: ByteArray) {
        val session = current ?: return
        if (ready && !observing && !session.submit(record)) session.disconnect()
    }

    override fun releaseHeldInput() {
        input(byteArrayOf(3,0,0,0,0,0,0,0))
        keys.clear()
        buttons = 0
    }

    override fun sendKey(keysym: Int, pressed: Boolean) {
        if (ready && !observing) keys.send(keysym, pressed, ::input)
    }

    override fun sendPointer(x: Int, y: Int, buttonMask: Int) {
        buttons = buttonMask and 7
        pointer(x, y, 0, 0)
    }

    override fun sendWheel(x: Int, y: Int, step: WheelStep) = pointer(x, y, step.stepsX, step.stepsY)

    internal fun sendScroll(x: Int, y: Int, dx: Int, dy: Int) =
        pointer(x, y, dx.coerceIn(-32, 32), dy.coerceIn(-32, 32))

    private fun pointer(x: Int, y: Int, dx: Int, dy: Int) {
        if (x !in 0 until width || y !in 0 until height) return
        input(byteArrayOf(1, buttons.toByte(), (x shr 8).toByte(), x.toByte(),
            (y shr 8).toByte(), y.toByte(), dx.toByte(), dy.toByte()))
    }

    // Full desktop is decoded directly into the texture. The shared viewport crops it locally.
    override suspend fun setViewport(x: Int, y: Int, width: Int, height: Int, screenPixelWidth: Int) = Unit
    override suspend fun checkpointPreview() = Unit
    override val lastUserInputAt: Long? = null
    override fun lastUploadProgressAt(handle: Int): Long? = null
    override suspend fun requestRecoveryFrame() = Unit
    override suspend fun failStalledTransport(lastObservedFrame: Long, stillStalled: () -> Boolean) = false
    override suspend fun requestClipboard() = false
    override suspend fun setClipboardSharing(enabled: Boolean) = Unit
    override fun spiceUploadTarget(): SpiceUploadTarget? = null

    private fun unsupported(): Nothing = throw UnsupportedOperationException()
    override suspend fun sendClipboard(text: String, automatic: Boolean) = unsupported()
    override suspend fun copyRegion(x: Int, y: Int, width: Int, height: Int) = unsupported()
    override suspend fun setQuality(quality: QualityPreset) = unsupported()
    override suspend fun setFrameUpdatePolicy(policy: FrameUpdatePolicy) = unsupported()
    override suspend fun playSpiceAudio() = unsupported()
    override fun nextTransferHandle() = unsupported()
    override suspend fun announceUpload(handle: Int, fileUrls: List<String>) = unsupported()
    override suspend fun uploadDestination(handle: Int, folder: String) = unsupported()
    override suspend fun uploadSummary(handle: Int, totalBytes: Long, files: Int, directories: Int) = unsupported()
    override suspend fun uploadEntry(handle: Int, entry: TransferEntry) = unsupported()
    override suspend fun uploadData(handle: Int, chunk: ByteArray) = unsupported()
    override suspend fun uploadComplete(handle: Int) = unsupported()
    override suspend fun cancelTransfer(handle: Int) = unsupported()
    override suspend fun startDragOut(handle: Int) = unsupported()
    override suspend fun requestDownload(handle: Int, path: String) = unsupported()
    override suspend fun startDownload(handle: Int, path: String, root: String) = unsupported()
    override suspend fun requestCurtainMode(enabled: Boolean) = unsupported()
    override suspend fun selectDisplay(displayId: Int?) = unsupported()
}
