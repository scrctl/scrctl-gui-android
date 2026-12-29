package org.scrctl.android.gui.session

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.Surface
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.FrameUpdatePolicy
import org.scrctl.android.gui.data.QualityPreset
import uniffi.rfb_ffi.GsConfig
import uniffi.rfb_ffi.GsEvent
import uniffi.rfb_ffi.GsException
import uniffi.rfb_ffi.GsSession

/** Main-thread session owner. Native input methods enqueue commands without waiting for the peer. */
internal class SunshineRemoteSession(
    private val context: Context,
    target: Connection,
    private var observing: Boolean,
) : RemoteSession {
    val setup = GsSetup(context, target)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val channel = Channel<SessionEvent>(Channel.UNLIMITED)
    override val events = channel.receiveAsFlow()
    private val output = MutableStateFlow<Surface?>(null)
    private val keys = SunshineKeys()
    private var pointer: SunshinePointer? = null
    private var worker: Job? = null
    private var current: GsSession? = null
    private var selecting = false
    private val background = VideoBackground(scope, stop = {
        // A user may need the browser to authorize a PIN. No video runs during selection.
        worker?.takeIf { it.isActive && !selecting }?.also {
            stop()
            post(SessionEvent.BackgroundPaused)
        }
    }, resume = { open(restoring = true) })
    internal val gamepads = SunshineGamepads { state -> current?.gamepad(state) }
    internal val acceptsGamepads get() = input() != null
    private var width = 0
    private var height = 0
    private var sequence = 0L
    @Volatile private var audioEnabled = false

    private fun post(event: SessionEvent) { channel.trySend(event) }

    fun setSurface(next: Surface?) {
        val old = output.value
        if (old === next) return
        if (!scope.isActive) {
            next?.release()
            return
        }
        suspendInput()
        output.value = next
        old?.release()
    }

    private fun suspendInput(ending: Boolean = false) {
        if (ending) gamepads.disconnect() else gamepads.pause(SystemClock.uptimeMillis())
        if (pointer == null) return
        releaseHeldInput()
        pointer = null
        post(SessionEvent.InputSuspended(true))
    }

    private fun picture(surface: Surface?, stream: GsEvent.Ready) {
        if (surface == null) {
            suspendInput()
            return
        }
        if (output.value !== surface || !surface.isValid) return
        val w = stream.width.toInt()
        val h = stream.height.toInt()
        if (width == 0) {
            post(SessionEvent.Connected(w, h, false, false, false, false))
        } else if (width != w || height != h) {
            suspendInput()
            post(SessionEvent.Resized(w, h))
        }
        width = w
        height = h
        pointer = SunshinePointer(w, h)
        // TextureView presents subsequent buffers directly. Recompose only on first output or recovery.
        post(SessionEvent.Frame(++sequence, null, SessionEvent.Viewport(0, 0, w, h, 1)))
        post(SessionEvent.InputSuspended(false))
    }

    override suspend fun connect(macSessionChoice: MacSessionChoice?) {
        check(macSessionChoice == null)
        open(restoring = false)
    }

    private fun open(restoring: Boolean) {
        if (!scope.isActive || worker?.isActive == true) return
        post(SessionEvent.Connecting)
        worker = scope.launch {
            width = 0
            height = 0
            selecting = true
            try {
                val config = setup.choose(observing, restoring, background::awaitForeground)
                val reason = try {
                    background.awaitForeground()
                    selecting = false
                    // Pairing can outlive the view when the user switches to the host's PIN page.
                    checkNotNull(withTimeoutOrNull(10_000) { output.first { it?.isValid == true } })
                    stream(config)
                } finally {
                    config.identity.fill(0)
                }
                ensureActive()
                post(SessionEvent.Disconnected(reason.takeIf { it.isNotBlank() }))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                val message = when {
                    error is SunshineDecoderFailure -> context.getString(R.string.sunshine_decoder_failed)
                    error is GsException.Failed -> error.reason
                    selecting && error is IllegalStateException -> error.message
                    else -> null
                }
                post(SessionEvent.Failed(message ?: context.getString(R.string.sunshine_stream_failed)))
            }
        }
    }

    private suspend fun stream(config: GsConfig): String = withContext(Dispatchers.IO) {
        val transport = try {
            GsSession.open(config)
        } finally {
            config.identity.fill(0)
        }
        // The worker might be cancelled after open but before the main thread acquires
        // the session. The IO owner still closes the handle in that case.
        transport.use { session ->
            try {
                withContext(Dispatchers.Main.immediate) {
                    ensureActive()
                    current = session
                    if (config.viewOnly != observing) session.setViewOnly(observing)
                }
                session.receiveSunshine(
                    config.fps.toInt(), { output.value }, { config.audio && audioEnabled },
                ) { surface, ready ->
                    withContext(Dispatchers.Main.immediate) {
                        ensureActive()
                        if (current === session) picture(surface, ready)
                    }
                }
            } finally {
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    if (current === session) {
                        suspendInput(ending = true)
                        audioEnabled = false
                        current = null
                    }
                    session.disconnect()
                }
            }
        }
    }

    override fun setForeground(visible: Boolean, transferring: Boolean) {
        background.update(visible, false)
    }

    private fun stop() {
        suspendInput(ending = true)
        audioEnabled = false
        worker?.cancel()
        current?.disconnect()
    }

    override suspend fun disconnect() {
        background.close()
        stop()
        worker?.join()
    }

    override suspend fun reconnect() {
        stop()
        worker?.join()
        background.awaitForeground()
        connect()
    }

    override fun close() {
        background.close()
        stop()
        setSurface(null)
        scope.cancel()
        channel.close()
    }

    fun setAudioEnabled(enabled: Boolean) { audioEnabled = enabled }

    override fun setObserveMode(enabled: Boolean) {
        if (observing == enabled) return
        if (enabled) {
            gamepads.disconnect()
            releaseHeldInput()
        }
        observing = enabled
        current?.setViewOnly(enabled)
    }

    override fun releaseHeldInput() {
        keys.clear()
        pointer?.clear()
        gamepads.neutralize(SystemClock.uptimeMillis())
        current?.releaseInput()
    }

    private fun input() = current?.takeIf { !observing && pointer != null }

    override fun sendPointer(x: Int, y: Int, buttonMask: Int) {
        val session = input() ?: return
        pointer?.move(x, y, buttonMask, session::mouseAbsolute, session::mouseButton)
    }

    override fun sendWheel(x: Int, y: Int, step: WheelStep) {
        val session = input() ?: return
        if (pointer?.move(x, y, null, session::mouseAbsolute, session::mouseButton) == true) {
            session.scroll((-120 * step.stepsY).toShort(), (120 * step.stepsX).toShort())
        }
    }

    override fun sendKey(keysym: Int, pressed: Boolean) {
        val session = input() ?: return
        keys.send(keysym, pressed, session::key, session::text)
    }

    fun sendText(text: String): Boolean {
        val session = input() ?: return false
        if (!validSunshineText(text)) return false
        session.text(text)
        return true
    }

    suspend fun screenshotBitmap(): Bitmap? = withContext(Dispatchers.Main.immediate) {
        val visible = pointer ?: return@withContext null
        val surface = output.value?.takeIf { it.isValid } ?: return@withContext null
        val bitmap = createBitmap(width, height)
        suspendCancellableCoroutine { result ->
            try {
                PixelCopy.request(surface, bitmap, { status ->
                    val valid = result.isActive && status == PixelCopy.SUCCESS &&
                        output.value === surface && pointer === visible
                    if (!valid) bitmap.recycle()
                    result.resumeWith(Result.success(if (valid) bitmap else null))
                }, Handler(Looper.getMainLooper()))
            } catch (_: IllegalArgumentException) {
                bitmap.recycle()
                result.resumeWith(Result.success(null))
            }
        }
    }

    // Local zoom and cropping do not change the remote application's resolution.
    override suspend fun setViewport(x: Int, y: Int, width: Int, height: Int, screenPixelWidth: Int) = Unit
    override suspend fun checkpointPreview() = Unit
    override suspend fun requestRecoveryFrame() { current?.requestIdr() }
    override suspend fun failStalledTransport(lastObservedFrame: Long, stillStalled: () -> Boolean) = false
    override val lastUserInputAt: Long? = null
    override fun lastUploadProgressAt(handle: Int): Long? = null
    override fun spiceUploadTarget(): SpiceUploadTarget? = null
    override suspend fun requestClipboard() = false
    override suspend fun setClipboardSharing(enabled: Boolean) { check(!enabled) }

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
