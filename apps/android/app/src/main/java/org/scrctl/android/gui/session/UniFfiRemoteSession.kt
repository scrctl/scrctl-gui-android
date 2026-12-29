package org.scrctl.android.gui.session

import androidx.core.graphics.createBitmap
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect as BitmapRect
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.ConnectionPreviewStore
import org.scrctl.android.gui.data.FrameUpdateMode
import org.scrctl.android.gui.data.FrameUpdatePolicy
import org.scrctl.android.gui.data.QualityPreset
import org.scrctl.android.gui.data.ConnectionStore
import org.scrctl.android.gui.data.SshKeyStore
import org.scrctl.android.gui.data.resolveTunnel
import org.scrctl.android.gui.data.SshAuthMode
import org.scrctl.android.gui.data.SshKey
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import uniffi.rfb_ffi.ConnectionAttempt
import uniffi.rfb_ffi.MacSessionTarget
import uniffi.rfb_ffi.Rect
import uniffi.rfb_ffi.SessionConfig
import uniffi.rfb_ffi.SessionFailure
import uniffi.rfb_ffi.SessionFailureKind
import uniffi.rfb_ffi.SpiceViewerFile
import uniffi.rfb_ffi.SessionEvent as NativeEvent
import uniffi.rfb_ffi.RemoteSession as NativeSession
import uniffi.rfb_ffi.TransferEntry as NativeTransferEntry
import uniffi.rfb_ffi.TransferEntryKind as NativeKind
import uniffi.rfb_ffi.TransferProgress as NativeProgress
import uniffi.rfb_ffi.parseTransferAck
import uniffi.rfb_ffi.parseTransferProgress

/**
 * [RemoteSession] backed by the Rust core through the generated UniFFI bindings.
 *
 * The core hands out tightly packed BGRA8888 rectangles. The native blitter writes them
 * directly into a software bitmap. Two bitmaps are rotated so the
 * UI can keep drawing one while the poller fills the other.
 */
internal class UniFfiRemoteSession(
    private val context: Context,
    private val connection: Connection,
    private var quality: QualityPreset,
    private val sshKey: SshKey?,
    startInObserveMode: Boolean,
    private val previews: ConnectionPreviewStore? = null,
    enableVulkan: Boolean = false,
    private val viewer: uniffi.rfb_ffi.SpiceViewerFile? = null,
) : RemoteSession {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val spice = connection.isSpice
    private val spiceReadOnly = spice && startInObserveMode

    // A single consumer keeps FFI sends ordered even when a call suspends.
    private val inputQueue = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    @Volatile
    private var inputMode = InputMode(startInObserveMode)

    // Accessed only by the input consumer.
    private var inputTarget: NativeSession? = null
    private val heldKeys = mutableSetOf<Int>()
    private var heldPointer: Pair<Int, Int>? = null

    private class InputMode(val observing: Boolean)

    // Transfer requests and completion events must survive bursts of frame updates.
    private val _events = MutableSharedFlow<SessionEvent>(
        replay = if (connection.isHp) 0 else 1,
        extraBufferCapacity = 8,
        // Preserve clipboard and lifecycle events even when the canvas is busy.
    )
    override val events: Flow<SessionEvent> = _events.asSharedFlow()

    @Volatile
    private var session: NativeSession? = null

    @Volatile private var clipboardSharing = !connection.isHp && viewer == null && connection.sharedClipboard
    @Volatile private var agent = SessionEvent.SpiceAgent()
    @Volatile private var spiceLayoutAllowsResize = true
    private val nextSpiceUpload = AtomicInteger()
    private val audioLock = Mutex()
    private val clipboardSupported get() = !spice || (agent.clipboard && !inputMode.observing)
    @Volatile private var frameUpdatePolicy = connection.frameUpdatePolicy
    private val disposed = AtomicBoolean(false)
    private val openMutex = Mutex()
    private val policy = when {
        viewer != null -> BackgroundPolicy.KeepTransport
        spice -> BackgroundPolicy.ReleaseTransport
        else -> BackgroundPolicy.PauseUpdates
    }
    private val resumeTarget = if (!connection.isHp && viewer == null) {
        val store = ConnectionStore.shared(context)
        ResumeTarget(connection, store.find(connection.id), store.tunnels.value.singleOrNull {
            it.id == connection.tunnelId
        }?.revision)
    } else null
    @Volatile private var pauseRequested = false
    @Volatile private var transferActive = false
    private val visibilityChanges = AtomicInteger()
    // Protected by openMutex. Each new VNC transport starts with frame updates enabled.
    private val framePause = VncFramePause()
    private var parked = false
    // Protected by openMutex. Core consumes an imported file even on handshake failure.
    private var viewerConsumed = false
    private val attemptLock = Any()
    private var pendingAttempt: ConnectionAttempt? = null
    @Volatile private var pausedAttempt: ConnectionAttempt? = null
    // Serializes viewport reallocation against frame rendering: the UI may
    // change the crop while the poller is painting the previous buffer.
    private val frameMutex = Mutex()
    private val output = VulkanOutput(enableVulkan, spice)
    private val vulkan = output.presenter
    fun usesVulkanTexture(display: DisplayScreen?) = output.usesTexture(display)
    val vulkanSubmission = vulkan?.submission
    private val surfaceGeneration = AtomicInteger()

    fun setVulkanSurface(surface: Surface?) {
        val presenter = vulkan
        if (presenter == null || disposed.get()) {
            surface?.release()
            return
        }
        val generation = surfaceGeneration.incrementAndGet()
        val transferred = AtomicBoolean()
        val job = scope.launch {
            frameMutex.withLock {
                if (disposed.get() || surfaceGeneration.get() != generation) {
                    return@withLock
                }
                transferred.set(true)
                presenter.replaceSurface(surface)
                output.decoder?.attachDecoder(session)
                // A new or lost Surface can be the last event on a stationary desktop.
                if (output.bgraOnly) resyncRequired = true
                val current = session ?: return@withLock
                if (cachedFrameGeneration == previewDisplayGeneration.get()) {
                    renderFrameLocked(current, emptyList())
                }
            }
        }
        job.invokeOnCompletion {
            if (!transferred.get()) surface?.release()
        }
    }

    private val displaySubscriptionMutex = Mutex()
    private var subscribedArea: PixelBounds? = null
    private var subscriptionLayout: SessionEvent.DesktopLayout? = null

    @Volatile private var pollJob: Job? = null

    // Rotating framebuffer pair. Written only by the poller; handed to the UI as
    // immutable-by-contract [SessionEvent.Frame] snapshots. Bitmaps use the
    // downscaled display size, not the server framebuffer size.
    private var front: Bitmap? = null
    private var back: Bitmap? = null
    // After rotation, only these pixels differ between front and back.
    private var backDamage: PixelBounds? = null
    private var resyncRequired = false
    private val backSyncPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }

    // Server framebuffer size and the visible crop Android keeps in memory.
    @Volatile private var serverWidth = 0
    @Volatile private var serverHeight = 0
    private var viewportX = 0
    private var viewportY = 0
    private var viewportWidth = 0
    private var viewportHeight = 0
    private var displayScale = 1
    // False while the UI still knows the previous crop; the new geometry is
    // published together with the first frame that fills it.
    private var viewportEmitted = true
    private var frameSequence = 0L
    // Valid until the corresponding bitmap is next written under frameMutex.
    private var diagnosticBackSequence: Long? = null
    private var diagnosticFrame: SessionEvent.Frame? = null
    private var cachedFrameGeneration: Int? = null

    private val previewDisplayGeneration = AtomicInteger()
    @Volatile private var previewSwitchingDisplay = false
    @Volatile private var previewSelectedDisplay: Int? = null

    // Sampled coverage and bitmap access are guarded by frameMutex.
    private var previewCoverage: DesktopPreviewCoverage? = null
    private var previewFrameGeneration = 0
    private var previewLayout: SessionEvent.DesktopLayout? = null
    private var previewSource: Bitmap? = null
    private var previewDirty = false
    private var previewCapturedAt: Long? = null
    private var hardwarePreviewSampleAt: Long? = null
    private var stagedPreview: Pair<ConnectionPreviewStore.Capture, Bitmap>? = null
    private var previewWrite: Job? = null
    private val previewPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    init {
        scope.launch {
            for (command in inputQueue) {
                command()
            }
        }
    }

    private var selectedMacSession: MacSessionChoice? = null
    @Volatile private var hasReceivedFirstFrame = false
    @Volatile private var lastPublishedRemoteFrame = 0L
    @Volatile override var lastUserInputAt: Long? = null
        private set
    @Volatile private var latestUploadProgress: Pair<Int, Long>? = null

    override fun lastUploadProgressAt(handle: Int): Long? =
        latestUploadProgress?.takeIf { it.first == handle }?.second

    override suspend fun connect(macSessionChoice: MacSessionChoice?) {
        selectedMacSession = macSessionChoice
        open(macSessionChoice)
    }

    override suspend fun reconnect() {
        if (disposed.get()) return
        open(selectedMacSession)
    }

    override fun loginSaved() { resumeTarget?.loginSaved() }

    override fun setForeground(visible: Boolean, transferring: Boolean) {
        transferActive = transferring
        val pause = policy.shouldPause(visible, transferring)
        if (disposed.get() || pauseRequested == pause) return
        pauseRequested = pause
        visibilityChanges.incrementAndGet()
        if (pause && spice) synchronized(attemptLock) {
            pendingAttempt?.let {
                pausedAttempt = it
                it.cancel()
            }
        }
        reconcileVisibility()
    }

    private fun reconcileVisibility() {
        scope.launch {
            val restore = openMutex.withLock {
                if (disposed.get()) return@launch
                if (!spice) {
                    session?.let { syncFrameUpdates(it) }
                } else if (pauseRequested && pollJob?.isActive == true) {
                    detach()
                    parkTransport()
                }
                parked && !pauseRequested
            }
            if (restore) open(selectedMacSession, restoring = true)
        }
    }

    private suspend fun parkTransport() {
        if (parked || disposed.get()) return
        parked = true
        _events.emit(SessionEvent.BackgroundPaused)
    }

    private suspend fun syncFrameUpdates(current: NativeSession) {
        val pause = pauseRequested
        if (pollJob?.isActive != true || disposed.get()) return
        // Core acknowledges this command from its read loop. A full event queue requires the
        // poller to keep draining it, including layout changes taking displaySubscriptionMutex.
        val changed = framePause.sync(pause, { _events.emit(SessionEvent.RefreshOnResume) },
            current::setFrameUpdatesPaused)
        if (changed || disposed.get() || pollJob?.isActive != true) return
        if (transferActive || selectedMacSession == MacSessionChoice.Guest) {
            // Never interrupt a transfer or silently issue another guest access request.
            // Keep polling the existing session and let its foreground watchdog detect loss.
            if (!pause) try {
                withTimeoutOrNull(5_000) { current.requestRefresh() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Log.w(TAG, "VNC refresh unavailable after foregrounding")
            }
            return
        }
        detach()
        parkTransport()
    }

    override suspend fun requestRecoveryFrame() {
        if (spice || pauseRequested) return
        displaySubscriptionMutex.withLock {
            val current = session ?: return
            current.requestRefresh()
        }
    }

    override suspend fun failStalledTransport(
        lastObservedFrame: Long,
        stillStalled: () -> Boolean,
    ): Boolean {
        val expected = session ?: return false
        return openMutex.withLock {
            if (disposed.get() || pauseRequested || transferActive ||
                session !== expected || pollJob?.isActive != true ||
                lastPublishedRemoteFrame != lastObservedFrame || !stillStalled()
            ) {
                return@withLock false
            }
            withContext(NonCancellable) {
                detach()
                if (!disposed.get()) {
                    _events.emit(
                        SessionEvent.Failed(context.getString(R.string.session_error_no_picture), retryable = true),
                    )
                }
            }
            true
        }
    }

    private suspend fun requestProxmoxConsole(revision: String?, closed: () -> Boolean): SpiceViewerFile? = try {
        ProxmoxSessions.open(connection, revision, closed)
    } catch (login: ProxmoxLoginRequired) {
        val challenge = if (login.expired) CredentialChallenge.Rejected else CredentialChallenge.MissingPassword
        if (!closed()) _events.emit(SessionEvent.Failed(context.getString(R.string.pve_login), challenge))
        null
    } catch (error: SessionFailure.Session) {
        val network = error.kind == SessionFailureKind.NETWORK || error.kind == SessionFailureKind.CONNECTION_REFUSED
        val reason = if (network) R.string.pve_unreachable else R.string.pve_console_failed
        if (!closed()) _events.emit(SessionEvent.Failed(context.getString(reason), retryable = network))
        null
    }

    private suspend fun open(macSessionChoice: MacSessionChoice? = null, restoring: Boolean = false) = openMutex.withLock {
        if (disposed.get() || viewerConsumed || restoring && !parked) return@withLock
        if (pauseRequested) return@withLock parkTransport()
        parked = false
        detach()
        if (disposed.get()) return
        if (pauseRequested) return@withLock parkTransport()
        lastUserInputAt = null
        latestUploadProgress = null
        lastPublishedRemoteFrame = 0L
        agent = SessionEvent.SpiceAgent()
        spiceLayoutAllowsResize = true // no layout received on this transport yet
        _events.emit(SessionEvent.Connecting)

        val errorRes = connection.protocolError()
        if (errorRes != null) {
            _events.emit(SessionEvent.Failed(context.getString(errorRes)))
            return
        }

        val tunnel = try {
            connection.resolveTunnel(ConnectionStore.shared(context).tunnels.value).also {
                require(it == null || viewer == null)
            }
        } catch (_: IllegalArgumentException) {
            _events.emit(SessionEvent.Failed(context.getString(R.string.spice_tunnel_unsupported)))
            return
        }
        val ssh = if (spice) null else tunnel?.ssh ?: connection.ssh
        if ((spice || restoring) && resumeTarget != null &&
            !resumeTarget.matches(ConnectionStore.shared(context).find(connection.id), tunnel?.revision)
        ) {
            _events.emit(SessionEvent.Failed(context.getString(R.string.session_profile_changed)))
            return
        }
        val sshAuth = try {
            ssh?.authentication(
                if (tunnel != null && ssh.authMode == SshAuthMode.PrivateKey) SshKeyStore(context).find(ssh.keyId)
                else sshKey,
            )
        } catch (_: IllegalArgumentException) {
            _events.emit(SessionEvent.Failed(context.getString(R.string.session_error_ssh_key_missing)))
            return
        }
        val config = if (spice) null else SessionConfig(
            host = connection.host,
            port = connection.port.toUShort(),
            username = connection.username.ifBlank { null },
            password = connection.vncPassword.takeIf { macSessionChoice != MacSessionChoice.Guest && it.isNotEmpty() },
            shared = true,
            localCursor = true,
            quality = quality.jpegLevel,
            frameIntervalMs = 16u,
            wireguardConfig = tunnel?.wireGuardConfig ?: connection.wireGuardConfig,
            wireguardDnsFallback = tunnel == null,
            openvpnConfig = tunnel?.openVpnConfig ?: connection.openVpnConfig,
            sshHost = ssh?.let { it.host.ifBlank { connection.host } },
            sshPort = ssh?.let { it.port.toUShort() },
            sshUsername = ssh?.username?.ifBlank { null },
            sshAuth = sshAuth,
            sshHostKeyFingerprint = ssh?.hostKeyFingerprint?.ifBlank { null },
        )

        val target = when {
            macSessionChoice == MacSessionChoice.Guest -> MacSessionTarget.GUEST
            macSessionChoice == MacSessionChoice.Personal -> MacSessionTarget.PERSONAL
            macSessionChoice == MacSessionChoice.Share -> MacSessionTarget.SHARED
            else -> null
        }
        val frameUpdateMode = frameUpdatePolicy.initialMode
        val attempt = synchronized(attemptLock) {
            if (disposed.get()) return
            val candidate = if (!spice && frameUpdatePolicy == FrameUpdatePolicy.Auto) {
                ConnectionAttempt.withAutomaticFrameUpdates()
            } else {
                ConnectionAttempt.withFrameUpdates(!spice && frameUpdateMode == FrameUpdateMode.OnDemand)
            }
            candidate.also { pendingAttempt = it }
        }
        val connected = try {
            if (pauseRequested) return@withLock parkTransport()
            if (spice) {
                when {
                    viewer != null -> {
                        viewerConsumed = true
                        attempt.connectSpiceFile(viewer, spiceReadOnly)
                    }
                    connection.isProxmox -> {
                        val closed = { disposed.get() || pausedAttempt === attempt || pauseRequested }
                        connectProxmoxConsole(closed, { requestProxmoxConsole(tunnel?.revision, closed) }) {
                            attempt.connectSpiceFile(it, spiceReadOnly)
                        } ?: if (closed()) return@withLock parkTransport() else return
                    }
                    tunnel != null -> tunnel.openRoute(context).use { route ->
                        connection.connectSpiceTls(spiceReadOnly, routed = true) { host, port, ticket, ca, viewOnly ->
                            attempt.connectSpiceVia(route, host, port, ticket, ca, viewOnly)
                        }
                    }
                    else -> connection.connectSpiceTls(spiceReadOnly, connect = attempt::connectSpice)
                }
            } else {
                attempt.connect(checkNotNull(config), target)
            }
        } catch (cancelled: CancellationException) {
            if (pausedAttempt === attempt) return@withLock parkTransport()
            throw cancelled
        } catch (error: Exception) {
            if (disposed.get()) return
            if (pausedAttempt === attempt) return@withLock parkTransport()
            if (!spice) Log.w(TAG, "connect to ${connection.address} failed", error)
            if (!spice && error is SessionFailure.Session && error.kind == SessionFailureKind.MAC_SESSION_CHOICE_REQUIRED) {
                _events.emit(SessionEvent.MacSessionChoiceRequired)
            } else {
                _events.emit(failureEvent(error))
            }
            return
        } finally {
            synchronized(attemptLock) {
                pendingAttempt = null
                pausedAttempt = null
            }
            attempt.close()
        }

        try {
            if (disposed.get()) return
            if (spice && pauseRequested) return@withLock parkTransport()
            val size = connected.size()
            if (size == null) {
                _events.emit(
                    SessionEvent.Failed(context.getString(R.string.session_error_no_framebuffer)),
                )
                return
            }

            val width = size.width.toInt()
            val height = size.height.toInt()
            val scale = initialDisplayScale(width, height)
            previewCoverage = null
            previewLayout = null
            subscriptionLayout = null
            subscribedArea = null
            cachedFrameGeneration = null
            previewSelectedDisplay = null
            previewDirty = false
            previewCapturedAt = null
            stagedPreview = null
            if (!installViewport(width, height, 0, 0, width, height, scale)) {
                _events.emit(
                    SessionEvent.Failed(
                        context.getString(R.string.session_error_out_of_memory, width, height),
                    ),
                )
                return
            }
            viewportEmitted = true

            try {
                if (!spice) connected.setClipboardSharing(clipboardSharing && !inputMode.observing)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _events.emit(failureEvent(error))
                return
            }
            session = connected
            framePause.attached()
            _events.emit(
                SessionEvent.Connected(
                    width, height, !spice && connected.supportsCurtainMode(),
                    !spice && connected.isAppleRemote(),
                    !spice && connected.supportsFileUpload(), !spice && connected.supportsFileDownload(),
                    when {
                        spice -> null
                        connected.isAppleRemote() -> frameUpdateMode
                        else -> FrameUpdateMode.OnDemand
                    },
                    spiceAudio = spice && connected.supportsSpiceAudio(),
                ),
            )
            Log.i(
                TAG,
                "connected to ${connection.address} (${connected.serverName()}) at " +
                    "$width x $height, sampling 1/$scale",
            )
            pollJob = scope.launch { poll(connected) }
            if (pauseRequested) reconcileVisibility()
        } finally {
            // Ownership transfers to the poller only after setup has completed.
            if (pollJob == null) {
                if (session === connected) detach()
                else withContext(NonCancellable) { closeTransport(connected) }
            }
        }
    }

    private val shutdown = scope.launch(start = CoroutineStart.LAZY) {
        try {
            if (!connection.isHp) openMutex.withLock { detach() }
        } finally {
            try {
                withContext(NonCancellable) { frameMutex.withLock { vulkan?.stop() } }
            } finally {
                inputQueue.close()
                scope.cancel()
            }
        }
    }

    override suspend fun disconnect() {
        close()
        shutdown.join()
        _events.emit(SessionEvent.Disconnected())
    }

    override fun close() {
        disposed.set(true)
        synchronized(attemptLock) { pendingAttempt?.cancel() }
        shutdown.start()
    }

    // openMutex serializes detach with publication of a newly connected session.
    private suspend fun detach() {
        val current = session ?: return
        withContext(NonCancellable) {
            val job = pollJob
            pollJob = null
            job?.cancel()
            val pendingPreview = frameMutex.withLock {
                checkpointPreviewLocked(current)
                vulkan?.reset()
                output.decoder?.detachDecoder()
                previewWrite
            }
            val drained = CompletableDeferred<Unit>()
            inputQueue.send {
                try {
                    session = null
                    if (inputTarget === current) releaseHeldInput(current)
                } finally {
                    drained.complete(Unit)
                }
            }
            // Closing the Rust writer also wakes any send blocked on a stalled peer.
            if (withTimeoutOrNull(1_000L) { drained.await() } == null) {
                session = null
                current.disconnect()
                drained.await()
            }
            closeTransport(current)
            job?.join()
            pendingPreview?.join()
        }
    }

    override suspend fun checkpointPreview() {
        val current = session ?: return
        withContext(Dispatchers.IO) {
            frameMutex.withLock {
                if (session === current) checkpointPreviewLocked(current)
            }
        }
    }

    private fun checkpointPreviewLocked(current: NativeSession) {
        if (vulkan?.submission?.value?.hardwareDecoded == true && previews != null &&
            cachedFrameGeneration == previewDisplayGeneration.get()
        ) {
            paintSoftwareFrame(current, emptyList(), forceBaseline = true, upload = false, forcePreview = true)
        }
        writePreviewLocked(force = true)
    }

    suspend fun screenshotBitmap(): Bitmap? = withContext(Dispatchers.IO) {
        frameMutex.withLock {
            val current = session ?: return@withLock null
            val bitmap = paintSoftwareFrame(current, emptyList(), forceBaseline = true, upload = false)
            bitmap?.copy(Bitmap.Config.ARGB_8888, false)
        }
    }

    private suspend fun closeTransport(current: NativeSession) {
        try {
            current.disconnect()
        } finally {
            current.close()
        }
    }

    @Synchronized
    override fun setObserveMode(enabled: Boolean) {
        if (inputMode.observing == enabled || spiceReadOnly) return
        inputMode = InputMode(enabled)
        val current = session ?: return
        if (!spice || agent.clipboard) inputQueue.trySend {
            if (session === current && (!spice || agent.clipboard)) sendInput {
                current.setClipboardSharing(clipboardSharing && !inputMode.observing)
            }
        }
        if (!enabled) return

        // Drop old queued input, then release any buttons and keys already sent.
        inputQueue.trySend {
            if (session === current && inputTarget === current) {
                releaseHeldInput(current)
            }
        }
    }

    override fun releaseHeldInput() = enqueueInput { current -> releaseHeldInput(current) }

    private suspend fun releaseHeldInput(current: NativeSession) {
        heldPointer?.let { (x, y) ->
            sendInput { current.sendPointer(mask = 0u, x = x.toUShort(), y = y.toUShort()) }
        }
        for (keysym in heldKeys.reversed()) {
            sendInput { current.sendKey(down = false, keysym = keysym.toUInt()) }
        }
        heldPointer = null
        heldKeys.clear()
        inputTarget = null
    }

    override fun sendPointer(x: Int, y: Int, buttonMask: Int) {
        // The UI maps touches against the full server framebuffer.
        val serverX = x.coerceIn(0, (serverWidth - 1).coerceAtLeast(0))
        val serverY = y.coerceIn(0, (serverHeight - 1).coerceAtLeast(0))
        enqueueInput(userInput = true) { current ->
            current.sendPointer(
                mask = buttonMask.toUByte(),
                x = serverX.toUShort(),
                y = serverY.toUShort(),
            )
            heldPointer = if (buttonMask == 0) null else serverX to serverY
        }
    }

    override fun sendWheel(x: Int, y: Int, step: WheelStep) {
        if (!spice) return super<RemoteSession>.sendWheel(x, y, step)
        val serverX = x.coerceIn(0, (serverWidth - 1).coerceAtLeast(0)).toUShort()
        val serverY = y.coerceIn(0, (serverHeight - 1).coerceAtLeast(0)).toUShort()
        enqueueInput(userInput = true) { current ->
            current.sendScroll(serverX, serverY, step.stepsX, step.stepsY)
        }
    }

    override fun sendKey(keysym: Int, pressed: Boolean) {
        enqueueInput(userInput = true) { current -> sendKey(current, keysym, pressed) }
    }

    private suspend fun sendKey(current: NativeSession, keysym: Int, pressed: Boolean) {
        current.sendKey(down = pressed, keysym = keysym.toUInt())
        if (pressed) heldKeys.add(keysym) else heldKeys.remove(keysym)
    }

    override fun keyboardInput(): KeyboardInput? {
        val mode = inputMode
        val current = session ?: return null
        val reader = pollJob ?: return null
        fun connected() = !disposed.get() && !mode.observing && inputMode === mode &&
            session === current && pollJob === reader && reader.isActive
        if (!connected()) return null
        return KeyboardInput { keysym, modifier ->
            val caller = currentCoroutineContext()[Job]
            fun active() = caller?.isActive != false && connected()
            if (!active()) return@KeyboardInput false
            val done = CompletableDeferred<Boolean>()
            // Await each whole stroke. The queue never holds the preview or a backlog of characters.
            val queued = inputQueue.trySend {
                try {
                    if (!active() || heldKeys.isNotEmpty() || heldPointer != null) {
                        done.complete(false)
                    } else {
                        inputTarget = current
                        lastUserInputAt = SystemClock.elapsedRealtime()
                        done.complete(pressKeyboardKey(keysym, modifier, ::active) { key, down ->
                            sendKey(current, key, down)
                        })
                    }
                } catch (_: Exception) {
                    // Never include typed characters or native error details in a log.
                    done.complete(false)
                }
            }
            queued.isSuccess && done.await()
        }
    }

    override suspend fun sendClipboard(text: String, automatic: Boolean) {
        val current = checkNotNull(session)
        check(clipboardSupported && !inputMode.observing)
        if (automatic && (!clipboardSharing || viewer != null)) return
        try {
            current.sendClipboard(text, automatic)
        } catch (error: SessionFailure.Session) {
            if (error.kind == SessionFailureKind.INVALID_INPUT) throw ClipboardEncodingException()
            throw error
        }
    }

    private fun enqueueInput(userInput: Boolean = false, send: suspend (NativeSession) -> Unit) {
        val mode = inputMode
        if (mode.observing || disposed.get()) return
        val current = session ?: return

        if (userInput) lastUserInputAt = SystemClock.elapsedRealtime()
        inputQueue.trySend {
            // Compare the mode instance so input queued before a quick toggle
            // cannot be replayed when control is restored.
            if (inputMode === mode && session === current) {
                if (inputTarget !== current) {
                    inputTarget = current
                    heldKeys.clear()
                    heldPointer = null
                }
                sendInput { send(current) }
            }
        }
    }

    private suspend fun sendInput(send: suspend () -> Unit) {
        try {
            send()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "remote input failed", error)
        }
    }

    override suspend fun setClipboardSharing(enabled: Boolean) {
        val allowed = enabled && viewer == null
        clipboardSharing = allowed
        try {
            if (!spice || agent.clipboard) session?.setClipboardSharing(allowed && !inputMode.observing)
        } catch (error: Exception) {
            clipboardSharing = false
            throw error
        }
    }

    override suspend fun requestClipboard(): Boolean {
        val current = checkNotNull(session)
        check(clipboardSupported)
        return current.requestClipboard()
    }

    override suspend fun playSpiceAudio() {
        val current = checkNotNull(session)
        audioLock.withLock {
            check(spice && session === current && !disposed.get() && current.supportsSpiceAudio())
            playGuestAudio(current)
        }
    }

    override fun spiceUploadTarget(): SpiceUploadTarget? {
        val current = session ?: return null
        val mode = inputMode
        if (!spice || mode.observing || spiceReadOnly || !agent.upload || disposed.get()) return null
        return object : SpiceUploadTarget {
            override val id = nextSpiceUpload.updateAndGet { if (it == -1) 1 else it + 1 }.toUInt()

            private fun ensureActive() {
                check(!disposed.get() && session === current && inputMode === mode && agent.upload)
            }

            override suspend fun start(name: String, size: ULong) {
                ensureActive()
                current.startSpiceUpload(id, name, size)
            }

            override suspend fun write(chunk: ByteArray) {
                ensureActive()
                current.writeSpiceUpload(id, chunk)
            }

            override suspend fun finish() {
                ensureActive()
                current.finishSpiceUpload(id)
                ensureActive()
            }

            override suspend fun cancel() {
                if (session === current) current.cancelSpiceUpload(id)
            }
        }
    }

    override fun nextTransferHandle(): Int =
        session?.nextTransferHandle()?.toInt() ?: 0

    override suspend fun announceUpload(handle: Int, fileUrls: List<String>) {
        uploadSession().announceUpload(handle.toUInt(), fileUrls)
    }

    override suspend fun uploadDestination(handle: Int, folder: String) {
        uploadSession().uploadDestination(handle.toUInt(), folder)
    }

    override suspend fun uploadSummary(
        handle: Int,
        totalBytes: Long,
        files: Int,
        directories: Int,
    ) {
        uploadSession().uploadSummary(
            handle.toUInt(),
            totalBytes.toULong(),
            files.toUInt(),
            directories.toUInt(),
        )
    }

    override suspend fun uploadEntry(handle: Int, entry: TransferEntry) {
        val current = uploadSession()
        val kind = when (entry.kind) {
            TransferEntryKind.File -> NativeKind.FILE
            TransferEntryKind.Directory -> NativeKind.DIRECTORY
            TransferEntryKind.Symlink -> NativeKind.SYMLINK
        }
        current.uploadEntry(
            handle.toUInt(),
            NativeTransferEntry(
                kind = kind,
                name = entry.name,
                dataSize = entry.dataSize.toULong(),
                resourceSize = entry.resourceSize.toULong(),
                mode = entry.mode.toUShort(),
                nesting = entry.nesting.toUShort(),
                created = entry.created.toUInt(),
                accessed = entry.accessed.toUInt(),
                changed = entry.changed.toUInt(),
                modified = entry.modified.toUInt(),
                finderInfo = entry.finderInfo,
                linkTarget = entry.linkTarget,
            ),
        )
    }

    override suspend fun uploadData(handle: Int, chunk: ByteArray) {
        val current = uploadSession()
        current.uploadData(handle.toUInt(), chunk)
        if (session === current && chunk.isNotEmpty()) {
            latestUploadProgress = handle to SystemClock.elapsedRealtime()
        }
    }

    override suspend fun uploadComplete(handle: Int) {
        uploadSession().uploadComplete(handle.toUInt())
    }

    private fun uploadSession(): NativeSession {
        check(!spice)
        check(!inputMode.observing) { context.getString(R.string.session_observe_mode) }
        return checkNotNull(session)
    }

    override suspend fun cancelTransfer(handle: Int) {
        session?.cancelTransfer(handle.toUInt())
    }

    override suspend fun startDragOut(handle: Int) {
        session?.startDragOut(handle.toUInt())
    }

    override suspend fun requestDownload(handle: Int, path: String) {
        session?.requestDownload(handle.toUInt(), path)
    }

    override suspend fun startDownload(handle: Int, path: String, root: String) {
        check(!spice)
        checkNotNull(session).startDownload(handle.toUInt(), path, root)
    }

    override suspend fun requestCurtainMode(enabled: Boolean) {
        check(!spice && !inputMode.observing)
        session?.requestCurtainMode(enabled)
    }

    override suspend fun setDesktopSize(width: Int, height: Int): Boolean {
        val current = session ?: return false
        val mode = inputMode
        if ((spice && (!agent.resize || !spiceLayoutAllowsResize)) || mode.observing || disposed.get() ||
            width !in 320..8192 || height !in 200..8192 || width * height > 16_777_216
        ) return false
        return current.setDesktopSize(width.toUShort(), height.toUShort()) &&
            session === current && !disposed.get() &&
            (!spice || (agent.resize && spiceLayoutAllowsResize && inputMode === mode))
    }

    override suspend fun selectDisplay(displayId: Int?) {
        check(!spice)
        displaySubscriptionMutex.withLock {
            val current = checkNotNull(session)
            previewSwitchingDisplay = true
            previewDisplayGeneration.incrementAndGet()
            try {
                current.selectDisplay(displayId?.toUInt())
                check(session === current && !disposed.get())
                previewSelectedDisplay = displayId
                refreshDisplaySubscription(current)
            } finally {
                previewSwitchingDisplay = false
            }
        }
    }

    private fun selectedScreen(layout: SessionEvent.DesktopLayout?) =
        layout?.screens?.firstOrNull { it.id == previewSelectedDisplay }

    private suspend fun refreshDisplaySubscription(current: NativeSession) {
        // Apple rebases the selected screen; Core translates pointer input back
        // to the desktop coordinates when its input encoding requires it.
        val screen = selectedScreen(subscriptionLayout)
        current.setViewport(0u, 0u, screen?.width?.toUShort() ?: 0u, screen?.height?.toUShort() ?: 0u)
        subscribedArea = null
    }

    private suspend fun updateSubscription(
        current: NativeSession, generation: Int, visible: PixelBounds, width: Int, height: Int,
    ) {
        displaySubscriptionMutex.withLock {
            if (session !== current || disposed.get() || generation != previewDisplayGeneration.get() ||
                previewSwitchingDisplay || !current.isAppleRemote() || width != serverWidth || height != serverHeight
            ) return
            val screen = selectedScreen(subscriptionLayout)
            if (previewSelectedDisplay != null && screen == null) return
            val display = PixelBounds(0, 0, screen?.width ?: width, screen?.height ?: height)
            val previous = subscribedArea ?: display
            val next = subscriptionFor(visible, display, previous)
            if (next == previous) return
            // A new pan must not cancel bookkeeping after the native write has completed.
            try {
                withContext(NonCancellable) {
                    if (next == display && screen == null) {
                        current.setViewport(0u, 0u, 0u, 0u)
                    } else {
                        current.setViewport(
                            next.left.toUShort(), next.top.toUShort(), next.width.toUShort(), next.height.toUShort(),
                        )
                    }
                    subscribedArea = next.takeUnless { it == display }
                    Log.d(TAG, "Apple subscription $next")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Unable to update Apple viewport", error)
            }
        }
    }

    override suspend fun copyRegion(x: Int, y: Int, width: Int, height: Int): ByteArray {
        val current = session ?: return ByteArray(0)
        return withContext(Dispatchers.IO) {
            current.copyRegion(rect(x, y, width, height)) ?: ByteArray(0)
        }
    }

    override suspend fun setQuality(quality: QualityPreset) {
        check(!spice)
        val current = checkNotNull(session)
        current.setQuality(quality.jpegLevel)
        this.quality = quality
    }

    override suspend fun setFrameUpdatePolicy(policy: FrameUpdatePolicy): FrameUpdateMode = openMutex.withLock {
        check(!spice)
        val current = checkNotNull(session)
        val mode = policy.initialMode
        if (policy == FrameUpdatePolicy.Auto) {
            current.setAutomaticFrameUpdates()
        } else {
            current.setOnDemandUpdates(mode == FrameUpdateMode.OnDemand)
        }
        check(session === current && !disposed.get())
        frameUpdatePolicy = policy
        mode
    }

    internal fun tryReadDiagnosticPixels(
        frame: SessionEvent.Frame, pixels: IntArray, x: Int, y: Int, width: Int, height: Int, rows: Int,
    ): Boolean {
        if (!frameMutex.tryLock()) return false
        try {
            val bitmap = frame.bitmap ?: return false
            if (diagnosticFrame !== frame && (bitmap !== back || diagnosticBackSequence != frame.sequence)) {
                return false
            }
            for (index in 0 until rows) {
                val row = y + diagnosticRow(index, rows, height)
                bitmap.getPixels(pixels, index * width, width, x, row, width, 1)
            }
            return true
        } finally {
            frameMutex.unlock()
        }
    }

    override fun trafficBytes() = session?.trafficTotals()?.let { it.received.toLong() to it.sent.toLong() }

    override fun setFrameDiagnosticsEnabled(enabled: Boolean) {
        session?.let { runCatching { it.setFrameDiagnosticsEnabled(enabled) } }
    }

    override fun frameDiagnostics(): FrameDiagnostics? =
        session?.let { native ->
            runCatching { native.frameDiagnostics() }.getOrNull()?.let { snapshot ->
                FrameDiagnostics(
                    received = snapshot.receivedUpdates.toLong(),
                    published = snapshot.publishedUpdates.toLong(),
                    pendingTcpBytes = snapshot.pendingTcpBytes?.toLong(),
                    receivedBytes = snapshot.receivedBytes.toLong(),
                    coalescedUpdates = snapshot.coalescedUpdates.toLong(),
                    livePauseCount = snapshot.livePauseCount.toLong(),
                    livePaused = snapshot.livePaused,
                    recentPixelEncodings = snapshot.recentPixelEncodings,
                )
            }
        }

    private val QualityPreset.jpegLevel: UByte
        get() = when (this) {
            QualityPreset.Low -> 3u
            QualityPreset.Balanced -> 6u
            QualityPreset.High -> 9u
        }

    override suspend fun setViewport(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        screenPixelWidth: Int,
    ) {
        val current = session ?: return
        val generation = previewDisplayGeneration.get()
        val (widthAtStart, heightAtStart) = frameMutex.withLock {
            if (session !== current || disposed.get() || serverWidth <= 0 || serverHeight <= 0) return
            serverWidth to serverHeight
        }
        val left = x.coerceIn(0, widthAtStart - 1)
        val top = y.coerceIn(0, heightAtStart - 1)
        val visible = PixelBounds(
            left, top,
            (x + width.coerceAtLeast(1)).coerceIn(left + 1, widthAtStart),
            (y + height.coerceAtLeast(1)).coerceIn(top + 1, heightAtStart),
        )
        if (!spice) updateSubscription(current, generation, visible, widthAtStart, heightAtStart)
        frameMutex.withLock {
            if (session !== current || disposed.get() || generation != previewDisplayGeneration.get() ||
                widthAtStart != serverWidth || heightAtStart != serverHeight
            ) return
            val visibleWidth = visible.width
            // One stored pixel per screen pixel keeps zoomed content sharp; the
            // budget guard coarsens only when a single viewport would be too large.
            var scale = (visibleWidth / screenPixelWidth.coerceAtLeast(1)).coerceAtLeast(1)
            // Keep a little slack around the visible area for panning, then align
            // outward to the sampling grid so server rectangles map without gaps.
            val margin = maxOf(64, visibleWidth / 12)
            val expandedWidth = minOf(serverWidth, visibleWidth + 2 * margin)
            val expandedHeight = minOf(serverHeight, visible.height + 2 * margin)
            while (scale < MAX_DISPLAY_SCALE &&
                ceilDiv(expandedWidth, scale).toLong() * ceilDiv(expandedHeight, scale) > MAX_VIEWPORT_PIXELS
            ) {
                scale++
            }
            val columns = cropAxis(visible.left, visible.right, serverWidth, margin, scale)
            val rows = cropAxis(visible.top, visible.bottom, serverHeight, margin, scale)
            val crop = PixelBounds(columns.first, rows.first, columns.last + 1, rows.last + 1)
            val existing = PixelBounds(viewportX, viewportY, viewportX + viewportWidth, viewportY + viewportHeight)
            if (front != null && canRetainCrop(existing, visible, crop, scale == displayScale)) return
            if (!installViewport(
                    serverWidth,
                    serverHeight,
                    crop.left,
                    crop.top,
                    crop.width,
                    crop.height,
                    scale,
                    reuseBuffers = true,
                )
            ) {
                _events.emit(
                    SessionEvent.Failed(
                        context.getString(R.string.session_error_out_of_memory_viewport),
                    ),
                )
                return
            }
            viewportEmitted = false
            Log.d(
                TAG,
                "viewport $crop " +
                    "sampling 1/$scale",
            )
            if (!previewSwitchingDisplay && cachedFrameGeneration == previewDisplayGeneration.get()) {
                withContext(Dispatchers.Default) {
                    renderFrameLocked(current, emptyList())
                }
            }
        }
    }

    private suspend fun poll(connected: NativeSession) {
        var terminal: SessionEvent = SessionEvent.Disconnected()
        var waitingForFirstFrame = true
        var deadline = SystemClock.elapsedRealtime() + FIRST_FRAME_TIMEOUT_MS
        var visibility = visibilityChanges.get()
        val refresh = scope.launch {
            if (spice) return@launch
            delay(FIRST_FRAME_REFRESH_MS)
            try {
                displaySubscriptionMutex.withLock {
                    if (!pauseRequested) connected.requestRefresh()
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                Log.w(TAG, "initial framebuffer refresh failed", error)
            }
        }
        try {
            while (true) {
                val event = if (waitingForFirstFrame) {
                    // A null event denotes EOF. Keep it distinct from a timed-out read.
                    var nextEvent: NativeEvent? = null
                    val remaining = deadline - SystemClock.elapsedRealtime()
                    val read = withTimeoutOrNull(remaining) {
                        nextEvent = connected.nextEvent()
                        true
                    }
                    if (read == null) {
                        if (!spice && (pauseRequested || visibility != visibilityChanges.get())) {
                            visibility = visibilityChanges.get()
                            deadline = SystemClock.elapsedRealtime() + FIRST_FRAME_TIMEOUT_MS
                            continue
                        }
                        terminal = SessionEvent.Failed(
                            context.getString(R.string.session_error_no_picture),
                            retryable = hasReceivedFirstFrame,
                        )
                        refresh.cancel()
                        connected.disconnect()
                        break
                    }
                    nextEvent
                } else {
                    connected.nextEvent()
                } ?: break
                when (event) {
                    is NativeEvent.Connected -> applySize(event.width.toInt(), event.height.toInt())
                    is NativeEvent.ContinuousUpdates -> if (!spice) {
                        val mode = if (event.live) FrameUpdateMode.Live else FrameUpdateMode.OnDemand
                        Log.i(TAG, "Frame delivery changed to $mode")
                        _events.emit(SessionEvent.ContinuousUpdates(mode))
                    }
                    is NativeEvent.Frame -> {
                        val rendered = renderFrame(connected, event)
                        if (waitingForFirstFrame && rendered) {
                            waitingForFirstFrame = false
                            hasReceivedFirstFrame = true
                            refresh.cancel()
                        }
                    }
                    is NativeEvent.Resized -> {
                        applySize(event.width.toInt(), event.height.toInt())
                        displaySubscriptionMutex.withLock {
                            if (subscribedArea != null || previewSelectedDisplay != null) {
                                refreshDisplaySubscription(connected)
                            }
                        }
                    }
                    is NativeEvent.DesktopLayout -> {
                        val layout = SessionEvent.DesktopLayout(
                            canResize = !spice && connected.supportsDesktopResize(),
                            width = event.width.toInt(),
                            height = event.height.toInt(),
                            screens = event.screens.map { screen ->
                                DisplayScreen(
                                    id = screen.id.toInt(),
                                    x = screen.x.toInt(),
                                    y = screen.y.toInt(),
                                    width = screen.width.toInt(),
                                    height = screen.height.toInt(),
                                    flags = screen.flags.toInt(),
                                )
                            },
                        )
                        if (spice && session === connected) spiceLayoutAllowsResize = layout.allowsSpiceResize
                        frameMutex.withLock {
                            applySizeLocked(layout.width, layout.height)
                            if (previewLayout != layout) {
                                previewLayout = layout
                                applyPreviewLayout()
                            }
                        }
                        displaySubscriptionMutex.withLock {
                            val previous = subscriptionLayout
                            val previousScreen = selectedScreen(previous)
                            subscriptionLayout = layout
                            val screen = selectedScreen(layout)
                            // A changed layout invalidates an old crop even if the selected
                            // display still has the same dimensions.
                            val unclipped = previous != null && screen != null && (
                                minOf(screen.width, layout.width) > minOf(screen.width, previous.width) ||
                                    minOf(screen.height, layout.height) > minOf(screen.height, previous.height)
                                )
                            if ((previous != layout && subscribedArea != null) ||
                                (screen != null && (screen != previousScreen || unclipped))
                            ) {
                                refreshDisplaySubscription(connected)
                            }
                        }
                        _events.emit(layout)
                    }
                    is NativeEvent.SpiceAgent -> if (spice && session === connected) {
                        val next = SessionEvent.SpiceAgent(event.clipboard, event.resize, event.upload)
                        if (next.clipboard && !agent.clipboard) {
                            // Agent restarts must not inherit automatic sharing from another transport.
                            try {
                                connected.setClipboardSharing(viewer == null && clipboardSharing && !inputMode.observing)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                agent = next.copy(clipboard = false)
                                _events.emit(agent)
                                continue
                            }
                        }
                        agent = next
                        _events.emit(next)
                    }
                    is NativeEvent.Clipboard -> if (clipboardSupported) _events.emit(SessionEvent.RemoteClipboard(event.text))
                    NativeEvent.Bell -> Log.d(TAG, "remote bell")
                    is NativeEvent.Cursor -> {
                        val width = event.width.toInt()
                        val height = event.height.toInt()
                        if (width == 0 || height == 0) {
                            _events.emit(SessionEvent.Cursor(null, 0, 0))
                        } else if (width.toLong() * height == event.pixels.size.toLong() / 4) {
                            val argb = IntArray(width * height)
                            bgraBytesToArgb(event.pixels, argb.size, argb)
                            val bitmap = Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888)
                            _events.emit(SessionEvent.Cursor(bitmap, event.hotspotX.toInt(), event.hotspotY.toInt()))
                        }
                    }
                    // Physical cursor capture is currently a desktop feature.
                    is NativeEvent.SpiceMouseMode -> Unit
                    is NativeEvent.PointerPosition -> if (spice) {
                        _events.emit(SessionEvent.PointerPosition(event.x.toInt(), event.y.toInt()))
                    }
                    is NativeEvent.UploadRequest, NativeEvent.ClipboardRequest, is NativeEvent.DragOutInfo,
                    is NativeEvent.FileTransfer, is NativeEvent.DownloadProgress, is NativeEvent.DownloadComplete ->
                        serviceEvent(event)
                    is NativeEvent.Disconnected -> {
                        if (!spice) Log.i(TAG, "remote closed the session: ${event.reason}")
                        terminal = if (event.kind == SessionFailureKind.UNKNOWN || event.kind == SessionFailureKind.CLOSED) {
                            SessionEvent.Disconnected(failureText(event.kind, event.reason))
                        } else {
                            failureEvent(event.kind, failureText(event.kind, event.reason))
                        }
                        break
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (!spice) Log.w(TAG, "session poll failed", error)
            if (!disposed.get()) {
                checkpointPreview()
                _events.emit(failureEvent(error))
            }
            return
        } finally {
            refresh.cancel()
            if (spice && session === connected) agent = SessionEvent.SpiceAgent()
        }
        if (!disposed.get()) {
            checkpointPreview()
            _events.emit(terminal)
        }
    }

    // HP owns the transport and video pump. Only consume its separate service queue.
    suspend fun collectHpServices(native: NativeSession) {
        check(session == null)
        session = native
        try {
            native.setClipboardSharing(clipboardSharing && !inputMode.observing)
            while (session === native) {
                val event = native.nextEvent() ?: break
                if (event is NativeEvent.Clipboard) {
                    if (!inputMode.observing) _events.emit(SessionEvent.RemoteClipboard(event.text))
                } else serviceEvent(event)
            }
        } finally {
            session = null
            latestUploadProgress = null
            native.destroy()
        }
    }

    private suspend fun serviceEvent(event: NativeEvent) {
        when (event) {
            is NativeEvent.UploadRequest ->
                _events.emit(
                    SessionEvent.UploadRequest(event.handle.toInt(), event.path),
                )
            NativeEvent.ClipboardRequest -> if (viewer == null && clipboardSupported && clipboardSharing && !inputMode.observing) {
                _events.emit(SessionEvent.ClipboardRequest)
            }
            is NativeEvent.DragOutInfo -> Unit
            is NativeEvent.FileTransfer -> handleFileTransfer(event)
            is NativeEvent.DownloadProgress ->
                _events.emit(
                    SessionEvent.DownloadProgress(
                        handle = event.handle.toInt(),
                        name = event.name,
                        bytes = event.bytes.toLong(),
                        total = event.total.toLong(),
                    ),
                )
            is NativeEvent.DownloadComplete ->
                _events.emit(
                    SessionEvent.DownloadComplete(
                        handle = event.handle.toInt(),
                        files = event.files.toInt(),
                        directories = event.directories.toInt(),
                        bytes = event.bytes.toLong(),
                        error = event.error,
                    ),
                )
            else -> Unit
        }
    }

    private suspend fun handleFileTransfer(event: NativeEvent.FileTransfer) {
        val handle = event.handle.toInt()
        when (event.subtype.toInt()) {
            0xC8 -> when (val progress = parseTransferProgress(event.payload)) {
                is NativeProgress.Ratio ->
                    _events.emit(SessionEvent.TransferProgress(handle, progress.value, null))
                is NativeProgress.Name ->
                    _events.emit(SessionEvent.TransferProgress(handle, null, progress.name))
                null -> Unit
            }
            0x12C -> parseTransferAck(event.payload)?.let { message ->
                _events.emit(SessionEvent.TransferComplete(handle, message))
            }
            else -> _events.emit(
                SessionEvent.FileTransfer(handle, event.subtype.toInt(), event.payload),
            )
        }
    }

    private suspend fun applySize(width: Int, height: Int) {
        frameMutex.withLock { applySizeLocked(width, height) }
    }

    private suspend fun applySizeLocked(width: Int, height: Int) {
        if (width == serverWidth && height == serverHeight && front != null) return
        val scale = initialDisplayScale(width, height)
        if (!installViewport(width, height, 0, 0, width, height, scale)) {
            _events.emit(
                SessionEvent.Failed(
                    context.getString(R.string.session_error_out_of_memory, width, height),
                ),
            )
            return
        }
        // The UI resets its crop to the whole framebuffer on resize.
        cachedFrameGeneration = null
        viewportEmitted = true
        _events.emit(SessionEvent.Resized(width, height, !spice && session?.supportsDesktopResize() == true))
    }

    private suspend fun installViewport(
        serverWidth: Int,
        serverHeight: Int,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        scale: Int,
        reuseBuffers: Boolean = false,
    ): Boolean {
        val bitmapWidth = ceilDiv(width, scale)
        val bitmapHeight = ceilDiv(height, scale)
        // Keep a small final image of the previous viewport if the new one
        // never becomes complete. Allocating the new canvas drops the old buffers.
        capturePreviewLocked()?.let { stagedPreview = it }
        // Never clear the published front. A changed crop repaints the entire
        // back buffer before rotating it, even when storage can be reused.
        val reuse = reuseBuffers && front?.width == bitmapWidth && front?.height == bitmapHeight &&
            back?.width == bitmapWidth && back?.height == bitmapHeight
        val allocated = reuse || withContext(Dispatchers.Default) {
            runCatching { allocate(bitmapWidth, bitmapHeight) }.isSuccess
        }
        if (!allocated) {
            Log.w(TAG, "unable to allocate $bitmapWidth x $bitmapHeight bitmaps")
            return false
        }
        this.serverWidth = serverWidth
        this.serverHeight = serverHeight
        this.viewportX = x
        this.viewportY = y
        this.viewportWidth = width
        this.viewportHeight = height
        this.displayScale = scale
        // An initial damage rectangle may be smaller than a new or reused bitmap.
        if (output.bgraOnly) resyncRequired = true
        resetPreviewCoverage()
        return true
    }

    private suspend fun renderFrame(connected: NativeSession, event: NativeEvent.Frame): Boolean =
        frameMutex.withLock {
            if (!previewSwitchingDisplay && previewFrameGeneration != previewDisplayGeneration.get()) {
                resetPreviewCoverage()
            }
            if (event.rects.isEmpty()) return@withLock false
            val generation = previewDisplayGeneration.get()
            val switching = previewSwitchingDisplay
            val rendered = renderFrameLocked(connected, event.rects, event.sequence)
            if (rendered && !switching && generation == previewDisplayGeneration.get()) {
                cachedFrameGeneration = generation
            }
            rendered
        }

    private fun resetPreviewCoverage() {
        previewCoverage = if (previews != null && viewportWidth > 0 && viewportHeight > 0) {
            DesktopPreviewCoverage(viewportX, viewportY, viewportWidth, viewportHeight)
        } else {
            null
        }
        previewFrameGeneration = previewDisplayGeneration.get()
        previewSource = null
        previewDirty = false
        applyPreviewLayout()
    }

    private fun applyPreviewLayout() {
        val layout = previewLayout ?: return
        if (previewSelectedDisplay == null && layout.width == serverWidth &&
            layout.height == serverHeight && layout.screens.isNotEmpty()
        ) {
            previewCoverage?.restrictToDisplays(
                layout.screens,
                wholeDesktop = viewportX == 0 && viewportY == 0 &&
                    viewportWidth == serverWidth && viewportHeight == serverHeight,
            )
        }
    }

    private fun capturePreviewLocked(): Pair<ConnectionPreviewStore.Capture, Bitmap>? {
        if (!previewDirty || previewCoverage?.complete != true || previewSwitchingDisplay ||
            previewFrameGeneration != previewDisplayGeneration.get()
        ) return null
        val source = previewSource ?: return null
        val capture = previews?.beginCapture(connection.id) ?: return null
        return runCatching {
            val scale = minOf(1f, 640f / source.width, 360f / source.height)
            val width = (source.width * scale).roundToInt().coerceAtLeast(1)
            val height = (source.height * scale).roundToInt().coerceAtLeast(1)
            val bitmap = createBitmap(width, height)
            Canvas(bitmap).drawBitmap(source, null, BitmapRect(0, 0, width, height), previewPaint)
            previewDirty = false
            capture to bitmap
        }.onFailure { Log.w(TAG, "Could not capture the remote desktop preview", it) }.getOrNull()
    }

    private fun writePreviewLocked(force: Boolean) {
        val store = previews ?: return
        val now = SystemClock.elapsedRealtime()
        if (!force && previewCapturedAt?.let { now - it < PREVIEW_INTERVAL_MS } == true) return
        val snapshot = capturePreviewLocked() ?: stagedPreview ?: return
        stagedPreview = null
        previewWrite = store.writeAsync(snapshot.first, snapshot.second)
        previewCapturedAt = now
    }

    private suspend fun renderFrameLocked(
        connected: NativeSession, damage: List<Rect>, sequence: ULong? = null,
    ): Boolean {
        val viewport = SessionEvent.Viewport(viewportX, viewportY, viewportWidth, viewportHeight, displayScale)
        val decoder = output.decoder
        decoder?.attachDecoder(connected)
        if (decoder?.tryPresentDecoded(sequence, viewport) == true) {
            resyncRequired = true
            val now = SystemClock.elapsedRealtime()
            if (previews != null && !previewSwitchingDisplay &&
                hardwarePreviewSampleAt?.let { now - it < PREVIEW_INTERVAL_MS } != true
            ) {
                hardwarePreviewSampleAt = now
                paintSoftwareFrame(connected, emptyList(), forceBaseline = true, upload = false)
            }
            decoder.present(viewport, decoded = true)
            diagnosticBackSequence = null
            diagnosticFrame = null
            publishFrame(SessionEvent.Frame(++frameSequence, null, viewport, fromRemote = sequence != null))
            return true
        }
        val bitmap = paintSoftwareFrame(
            connected,
            damage,
            forceBaseline = vulkan?.needsBaseline(viewport) == true,
            upload = vulkan != null,
        ) ?: return false
        vulkan?.present(viewport, decoded = false)
        val frame = SessionEvent.Frame(++frameSequence, bitmap, viewport, fromRemote = sequence != null)
        diagnosticBackSequence = diagnosticFrame?.takeIf { it.bitmap === back }?.sequence
        diagnosticFrame = frame
        publishFrame(frame)
        return true
    }

    private suspend fun publishFrame(frame: SessionEvent.Frame) {
        if (frame.fromRemote) lastPublishedRemoteFrame = frame.sequence
        _events.emit(frame)
    }

    private fun paintSoftwareFrame(
        connected: NativeSession,
        damage: List<Rect>,
        forceBaseline: Boolean,
        upload: Boolean,
        forcePreview: Boolean = false,
    ): Bitmap? {
        val target = back ?: front ?: return null
        // Invalidate before the first possible write, including a failed or
        // preview-only paint that never publishes a new frame.
        diagnosticBackSequence = null
        if (diagnosticFrame?.bitmap === target) diagnosticFrame = null
        val scale = displayScale.coerceAtLeast(1)
        // A rotated back buffer can start with stale pixels. A new viewport,
        // GPU-only update, or failed partial paint requires a complete repaint.
        val needsBaseline = !viewportEmitted || resyncRequired || forceBaseline
        val rectangles = if (needsBaseline) {
            listOf(rect(viewportX, viewportY, viewportWidth, viewportHeight))
        } else {
            damage
        }
        val coversViewport = rectangles.any { rect ->
            rect.x.toInt() <= viewportX && rect.y.toInt() <= viewportY &&
                rect.x.toInt() + rect.width.toInt() >= viewportX + viewportWidth &&
                rect.y.toInt() + rect.height.toInt() >= viewportY + viewportHeight
        }
        var wrote = false
        var writtenDamage: PixelBounds? = null
        for (rect in rectangles) {
            val left = maxOf(rect.x.toInt(), viewportX)
            val top = maxOf(rect.y.toInt(), viewportY)
            val right = minOf(rect.x.toInt() + rect.width.toInt(), viewportX + viewportWidth)
            val bottom = minOf(rect.y.toInt() + rect.height.toInt(), viewportY + viewportHeight)
            if (right <= left || bottom <= top) continue

            val destLeft = left / scale - viewportX / scale
            val destWidth = (right - 1) / scale - left / scale + 1
            if (destWidth <= 0) continue

            // Limit the temporary native region buffer on very large desktops.
            val rowsPerBand = maxOf(1, MAX_BAND_PIXELS / destWidth)
            val bandSourceHeight = rowsPerBand * scale
            var bandTop = top
            while (bandTop < bottom) {
                val bandBottom = minOf(bottom, bandTop + bandSourceHeight)
                val destTop = bandTop / scale - viewportY / scale
                val destHeight = (bandBottom - 1) / scale - bandTop / scale + 1
                val count = destWidth * destHeight
                var paintedBand = false
                if (destTop >= 0 && destLeft >= 0 &&
                    destTop + destHeight <= target.height &&
                    destLeft + destWidth <= target.width &&
                    count > 0
                ) {
                    paintedBand = connected.withScaledFramePixels(
                        rect(left, bandTop, right - left, bandBottom - bandTop), scale.toUShort(), count
                    ) { pixels ->
                        if (!wrote && viewportEmitted) {
                            val replacement = PixelBounds(
                                destLeft, destTop, destLeft + destWidth,
                                (bottom - 1) / scale - viewportY / scale + 1,
                            )
                            front?.let { source ->
                                syncUncovered(backDamage, coversViewport, replacement) { region ->
                                    copyInto(target, source, region)
                                }
                            }
                        }
                        val painted = NativeFrameBitmap.write(target, destLeft, destTop, destWidth, destHeight, pixels)
                        if (painted && upload) {
                            vulkan?.upload(pixels, destLeft, destTop, destWidth, destHeight, target.width, target.height)
                        }
                        painted
                    }
                    if (paintedBand) {
                        val written = PixelBounds(destLeft, destTop, destLeft + destWidth, destTop + destHeight)
                        writtenDamage = writtenDamage?.union(written) ?: written
                        if (!previewSwitchingDisplay && previewFrameGeneration == previewDisplayGeneration.get()) {
                            previewCoverage?.record(left, bandTop, right - left, bandBottom - bandTop)
                        }
                        wrote = true
                    }
                }
                if (!paintedBand) {
                    // Never publish a partially written back bitmap. Rebuild it
                    // from the authoritative Core framebuffer, once per event.
                    resyncRequired = true
                    if (needsBaseline) return null
                    return paintSoftwareFrame(
                        connected, emptyList(), forceBaseline = true, upload = upload, forcePreview = forcePreview,
                    )
                }
                bandTop = bandBottom
            }
        }
        if (!wrote) return null
        finishPreviewFrame(target, forcePreview)

        viewportEmitted = true
        resyncRequired = false
        backDamage = writtenDamage
        val previous = front
        front = target
        back = previous ?: target
        return target
    }

    private fun finishPreviewFrame(bitmap: Bitmap, force: Boolean) {
        if (!previewSwitchingDisplay && previewFrameGeneration == previewDisplayGeneration.get() &&
            previewCoverage?.finishFrame() == true
        ) {
            previewSource = bitmap
            previewDirty = true
            writePreviewLocked(force)
        }
    }

    private fun copyInto(target: Bitmap, source: Bitmap, bounds: PixelBounds) {
        val region = BitmapRect(bounds.left, bounds.top, bounds.right, bounds.bottom)
        Canvas(target).drawBitmap(source, region, region, backSyncPaint)
    }

    private fun initialDisplayScale(width: Int, height: Int): Int {
        var scale = (width / INITIAL_TARGET_WIDTH).coerceAtLeast(1)
        while (scale < MAX_DISPLAY_SCALE &&
            ceilDiv(width, scale).toLong() * ceilDiv(height, scale) >
            MAX_VIEWPORT_PIXELS
        ) {
            scale++
        }
        return scale
    }

    private fun ceilDiv(value: Int, divisor: Int): Int =
        (value + divisor - 1) / divisor

    private fun allocate(width: Int, height: Int) {
        val a = createBitmap(width, height).apply {
            eraseColor(Color.BLACK)
        }
        val b = createBitmap(width, height).apply {
            eraseColor(Color.BLACK)
        }
        diagnosticBackSequence = null
        diagnosticFrame = null
        front = a
        back = b
        backDamage = null
        resyncRequired = false
    }

    private fun rect(x: Int, y: Int, width: Int, height: Int) = Rect(
        x = x.coerceIn(0, UShort.MAX_VALUE.toInt()).toUShort(),
        y = y.coerceIn(0, UShort.MAX_VALUE.toInt()).toUShort(),
        width = width.coerceIn(0, UShort.MAX_VALUE.toInt()).toUShort(),
        height = height.coerceIn(0, UShort.MAX_VALUE.toInt()).toUShort(),
    )

    private fun failureEvent(error: Exception): SessionEvent.Failed = when (error) {
        is SessionFailure.Session -> failureEvent(error.kind, failureText(error.kind, error.reason))
        else -> if (connection.isProxmox) SessionEvent.Failed(context.getString(R.string.pve_console_failed))
            else SessionEvent.Failed(error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName)
    }

    private fun failureEvent(kind: SessionFailureKind, reason: String): SessionEvent.Failed {
        if (spice && (kind == SessionFailureKind.AUTHENTICATION_FAILED || kind == SessionFailureKind.MISSING_PASSWORD)) {
            if (connection.isProxmox) return SessionEvent.Failed(context.getString(R.string.pve_console_rejected))
            val message = if (viewer != null) R.string.spice_file_expired else R.string.spice_ticket_rejected
            return SessionEvent.Failed(context.getString(message), ticketRejected = true)
        }
        val challenge = if (spice) null else when (kind) {
            SessionFailureKind.MAC_CREDENTIALS_REQUIRED -> CredentialChallenge.MacCredentials
            SessionFailureKind.MAC_GUEST_REQUEST_FAILED -> CredentialChallenge.MacGuestRejected
            SessionFailureKind.MISSING_USERNAME -> CredentialChallenge.MissingUsername
            SessionFailureKind.MISSING_PASSWORD -> CredentialChallenge.MissingPassword
            SessionFailureKind.AUTHENTICATION_FAILED -> CredentialChallenge.Rejected
            else -> null
        }
        val retryable = kind == SessionFailureKind.NETWORK || kind == SessionFailureKind.CONNECTION_REFUSED ||
            kind == SessionFailureKind.CLOSED
        return SessionEvent.Failed(reason, challenge, retryable)
    }

    private fun failureText(kind: SessionFailureKind, reason: String): String = when (kind) {
        SessionFailureKind.MAC_SESSION_CHOICE_REQUIRED -> context.getString(R.string.session_mac_choice_hint)
        SessionFailureKind.MAC_CREDENTIALS_REQUIRED -> context.getString(R.string.session_auth_required)
        SessionFailureKind.MAC_GUEST_REQUEST_FAILED -> context.getString(R.string.session_mac_guest_rejected)
        SessionFailureKind.UNKNOWN -> if (connection.isProxmox) context.getString(R.string.pve_console_failed) else reason
        SessionFailureKind.NETWORK -> context.getString(R.string.session_failure_network)
        SessionFailureKind.CONNECTION_REFUSED ->
            context.getString(R.string.session_failure_connection_refused)
        SessionFailureKind.MISSING_USERNAME ->
            context.getString(R.string.session_failure_missing_username)
        SessionFailureKind.MISSING_PASSWORD ->
            context.getString(R.string.session_failure_missing_password)
        SessionFailureKind.AUTHENTICATION_FAILED ->
            context.getString(R.string.session_failure_authentication)
        SessionFailureKind.UNSUPPORTED_VERSION ->
            context.getString(R.string.session_failure_unsupported_version)
        SessionFailureKind.UNSUPPORTED_SECURITY_TYPE ->
            context.getString(R.string.session_failure_unsupported_security)
        SessionFailureKind.PROTOCOL -> context.getString(R.string.session_failure_protocol)
        SessionFailureKind.DECODE -> context.getString(R.string.session_failure_decode)
        SessionFailureKind.TUNNEL -> context.getString(R.string.session_failure_tunnel)
        SessionFailureKind.SSH_TUNNEL -> context.getString(R.string.session_failure_ssh_tunnel)
        SessionFailureKind.CLOSED -> context.getString(R.string.session_failure_closed)
        SessionFailureKind.INVALID_INPUT ->
            context.getString(R.string.session_failure_invalid_input)
    }

    private companion object {
        const val TAG = "UniFfiRemoteSession"

        // The first paint assumes a phone-width target; the UI then sends its
        // exact pixel width through setViewport. The budget keeps a viewport
        // bitmap under ~16 MB.
        const val INITIAL_TARGET_WIDTH = 1080
        const val MAX_VIEWPORT_PIXELS = 6_000_000L
        const val MAX_DISPLAY_SCALE = 16
        const val MAX_BAND_PIXELS = 1_000_000
        const val PREVIEW_INTERVAL_MS = 10_000L
        const val FIRST_FRAME_REFRESH_MS = 5_000L
        const val FIRST_FRAME_TIMEOUT_MS = 45_000L
    }
}

// BGRA bytes are ARGB_8888's little-endian memory layout, so one bulk
// IntBuffer copy replaces a per-pixel conversion loop.
internal fun bgraBytesToArgb(pixels: ByteArray, count: Int, out: IntArray) {
    ByteBuffer.wrap(pixels).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(out, 0, count)
}
