package org.scrctl.android.gui.session

import androidx.core.graphics.createBitmap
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
    private val services: UniFfiRemoteSession = UniFfiRemoteSession(context, target, target.quality, null, observing),
) : RemoteSession by services {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val output = MutableStateFlow<Surface?>(null)
    private val channel = Channel<SessionEvent>(Channel.UNLIMITED)
    override val events = channel.receiveAsFlow()
    private var worker: Job? = null
    private var current: HpSession? = null
    private var ready = false
        set(value) {
            if (field == value) return
            field = value
            post(SessionEvent.InputSuspended(!value))
        }
    private val refresh = java.util.concurrent.atomic.AtomicBoolean()

    private val textureUpdates = java.util.concurrent.atomic.AtomicLong()

    fun textureUpdated() {
        if (org.scrctl.android.gui.BuildConfig.DEBUG) textureUpdates.incrementAndGet()
    }

    suspend fun screenshotBitmap(): android.graphics.Bitmap? {
        val surface = output.value?.takeIf { ready && it.isValid } ?: return null
        val bitmap = createBitmap(width, height)
        return suspendCancellableCoroutine { result ->
            try {
                android.view.PixelCopy.request(surface, bitmap, { status ->
                    val valid = result.isActive && status == android.view.PixelCopy.SUCCESS &&
                        output.value === surface && ready
                    if (!valid) bitmap.recycle()
                    result.resumeWith(Result.success(if (valid) bitmap else null))
                }, android.os.Handler(android.os.Looper.getMainLooper()))
            } catch (_: IllegalArgumentException) {
                bitmap.recycle()
                result.resumeWith(Result.success(null))
            }
        }
    }

    fun refreshPicture() {
        if (current != null) refresh.set(true)
    }
    private var size = target.hpSize
    private var width = 0
    private var height = 0
    private var screenSize = 0 to 0
    private var orientationJob: Job? = null
    private var lastRequested: Pair<Int, Int>? = null
    private var resizingTo: Pair<Int, Int>? = null
    private var sequence = 0L

    fun screen(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        // adjustResize can make a portrait canvas wider than it is tall.
        // Ignore that temporary keyboard layout and intermediate rotation sizes.
        val orientation = context.resources.configuration.orientation
        if ((orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT && w > h) ||
            (orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE && w < h)) return
        screenSize = w to h
        orientationJob?.cancel()
        val session = current ?: return
        if (!ready || resizingTo != null || !size.startsWith("fit")) return
        val display = HpDisplay.parse(size)?.resolve(w, h) ?: return
        val x = display.width * display.scale
        val y = display.height * display.scale
        if (lastRequested == (x to y)) return
        if (width == x && height == y) {
            lastRequested = x to y
            return
        }
        orientationJob = scope.launch {
            delay(350)
            if (current !== session || !ready || resizingTo != null) return@launch
            releaseHeldInput()
            if (session.submit(byteArrayOf(9, 0, (x shr 8).toByte(), x.toByte(), (y shr 8).toByte(), y.toByte(), 0, 0))) {
                lastRequested = x to y
                resizingTo = x to y
                ready = false
            }
        }
    }
    private val store = ConnectionStore.shared(context)
    private val resumeTarget = ResumeTarget(target, store.find(target.id), target.hpTunnelRevision)
    private val background = VideoBackground(scope, stop = {
        worker?.takeIf { it.isActive && !choosingUpload }?.also {
            stop()
            post(SessionEvent.BackgroundPaused)
        }
    }, resume = { connect() })

    override fun setForeground(visible: Boolean, transferring: Boolean) {
        background.update(visible, transferring || choosingUpload)
    }

    override fun loginSaved() = resumeTarget.loginSaved()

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

    // The document picker or an in-flight transfer can outlive the TextureView.
    // Preserve the decoder's queue until the transfer finishes or the view returns.
    private var retained: android.graphics.SurfaceTexture? = null

    fun retainForPicker(texture: android.graphics.SurfaceTexture): Boolean {
        if ((!choosingUpload && !background.transferring) || retained != null) return false
        retained = texture
        return true
    }

    fun restoreAfterPicker(view: android.view.TextureView): Boolean {
        val texture = retained ?: return false
        retained = null
        view.setSurfaceTexture(texture)
        return true
    }

    private var picker: Job? = null
    val choosingUpload get() = picker?.isActive == true

    fun beginUploadPicker(onExpired: () -> Unit): Job? {
        if (!ready || observing || choosingUpload) return null
        val intent = android.content.Intent(context, HpPickerService::class.java)
        try {
            context.startForegroundService(intent) ?: return null
        } catch (_: IllegalStateException) {
            return null
        } catch (_: SecurityException) {
            return null
        }
        return scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                delay(120_000)
                // Let normal background policy take over when the picker token expires.
                // A concurrent download still owns the live transport.
                picker = null
                onExpired()
            } finally {
                context.stopService(intent)
            }
        }.also { picker = it }
    }

    fun finishUploadPicker(token: Job?): Boolean {
        if (picker !== token || token?.isActive != true) return false
        token.cancel()
        picker = null
        return ready && !observing
    }

    private fun interrupt() {
        if (worker?.isActive != true) return
        stop()
        post(SessionEvent.Failed(context.getString(R.string.session_status_disconnected)))
    }

    private fun stop() {
        orientationJob?.cancel()
        retained?.release()
        retained = null
        picker?.cancel()
        picker = null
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
            HpDisplay.parse(size) == null || (target.tunnelId != null && tunnel == null)) {
            post(SessionEvent.Failed(context.getString(R.string.hp_stale)))
            return
        }
        if (!resumeTarget.matches(store.find(target.id), tunnel?.revision)) {
            post(SessionEvent.Failed(context.getString(R.string.hp_stale)))
            return
        }
        if (!validHpField(target.username) || !validHpField(target.hpPassword)) {
            post(SessionEvent.Failed("", CredentialChallenge.MissingPassword))
            return
        }
        worker = scope.launch workerScope@ {
            var stage = HpStage.Surface
            var first = true
            try {
                val surface = withTimeoutOrNull(5000) { output.filterNotNull().first { it.isValid } }
                    ?: throw HpFailure(stage)
                stage = HpStage.Tunnel
                val route = tunnel?.openRoute(context)
                try {
                    ensureActive()
                    check((route == null) == (target.tunnelId == null))
                    check(tunnel == null || store.tunnels.value.contains(tunnel))
                    check(resumeTarget.matches(store.find(target.id), tunnel?.revision))
                    stage = HpStage.Login
                    val metrics = context.resources.displayMetrics
                    val display = checkNotNull(HpDisplay.parse(size)).resolve(
                        screenSize.first.takeIf { it > 0 } ?: metrics.widthPixels,
                        screenSize.second.takeIf { it > 0 } ?: metrics.heightPixels,
                    )
                    width = display.width * display.scale
                    height = display.height * display.scale
                    resizingTo = null
                    lastRequested = width to height
                    val dynamic = display.mode == "fit"
                    val request = "${display.width}x${display.height}@${display.scale}" + if (dynamic) "d" else ""
                    android.util.Log.i("ScrctlHP", "Display request $request")
                    val session = HpSession.openVia(target.host, request, target.username, target.hpPassword, route)
                    session.setBandwidthPreference(target.hpBandwidth.toUShort())
                    refresh.set(false)
                    current = session
                    var reader: Job? = null
                    val forwarding = launch(start = CoroutineStart.UNDISPATCHED) {
                        services.events.collect { if (current === session && it !is SessionEvent.Disconnected) post(it) }
                    }
                    try {
                        withContext(Dispatchers.IO) {
                            val probe = if (org.scrctl.android.gui.BuildConfig.DEBUG && width == 1920)
                                HpDecoderProbe(java.io.File(context.cacheDir, "hp-test-software"), textureUpdates)
                            else null
                            session.renderHp(surface, width, height, refresh, probe, { w, h ->
                                withContext(Dispatchers.Main.immediate) dimensions@ {
                                    if (current !== session) return@dimensions
                                    // MediaCodec reports the cropped output of this stream.
                                    // A Mac may keep the old size or substitute another one.
                                    resizingTo = null
                                    if (!dynamic && w in width..width+15 && h in height..height+15) return@dimensions
                                    check(session.submit(byteArrayOf(11, 0, (w shr 8).toByte(), w.toByte(),
                                        (h shr 8).toByte(), h.toByte(), 0, 0)))
                                    if (w != width || h != height) {
                                        releaseHeldInput()
                                        width = w
                                        height = h
                                        if (!first) {
                                            post(SessionEvent.Resized(w,h))
                                            post(SessionEvent.Frame(++sequence, null, SessionEvent.Viewport(0,0,w,h,1)))
                                        }
                                    }
                                }
                            }) { shown ->
                                withContext(Dispatchers.Main.immediate) {
                                    ensureActive()
                                    if (!shown) releaseHeldInput()
                                    val becameReady = shown && !ready && resizingTo == null
                                    ready = shown && resizingTo == null
                                    if (becameReady) screen(screenSize.first, screenSize.second)
                                    if (shown && first) {
                                        first = false
                                        val native = checkNotNull(session.takeServices())
                                        val upload = native.supportsFileUpload()
                                        val download = native.supportsFileDownload()
                                        reader = this@workerScope.launch(start = CoroutineStart.UNDISPATCHED) {
                                            services.collectHpServices(native)
                                        }
                                        post(SessionEvent.Connected(width, height, false, true, upload, download))
                                        post(SessionEvent.Frame(++sequence, null, SessionEvent.Viewport(0, 0, width, height, 1)))
                                    }
                                }
                            }
                        }
                        throw HpFailure(HpStage.Closed)
                    } finally {
                        ready = false
                        orientationJob?.cancel()
                        retained?.release()
                        retained = null
                        picker?.cancel()
                        picker = null
                        current = null
                        session.disconnect()
                        forwarding.cancel()
                        reader?.cancel()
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
        background.awaitForeground()
        connect()
    }

    override suspend fun disconnect() {
        background.close()
        stop()
        worker?.join()
    }

    override fun close() {
        background.close()
        stop()
        services.close()
        scope.cancel()
        channel.close()
        setSurface(null)
    }

    override fun setObserveMode(enabled: Boolean) {
        if (enabled) releaseHeldInput()
        services.setObserveMode(enabled)
        observing = enabled
    }

    fun reportedKbps() = current?.reportedKbps()?.toInt()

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
        if (!ready || observing) return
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
    override suspend fun requestRecoveryFrame() = Unit
    override suspend fun failStalledTransport(lastObservedFrame: Long, stillStalled: () -> Boolean) = false
    override fun spiceUploadTarget(): SpiceUploadTarget? = null

    private fun unsupported(): Nothing = throw UnsupportedOperationException()
    override suspend fun copyRegion(x: Int, y: Int, width: Int, height: Int) = unsupported()
    override suspend fun setQuality(quality: QualityPreset) = unsupported()
    override suspend fun setFrameUpdatePolicy(policy: FrameUpdatePolicy) = unsupported()
    override suspend fun playSpiceAudio() = unsupported()
    override suspend fun requestCurtainMode(enabled: Boolean) = unsupported()
    override suspend fun selectDisplay(displayId: Int?) = unsupported()
}
