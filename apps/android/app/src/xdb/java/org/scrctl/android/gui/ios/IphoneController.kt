package org.scrctl.android.gui.ios

import android.content.Context
import android.graphics.Bitmap
import org.scrctl.android.gui.data.NearbyDevice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.scrctl.android.Geometry
import org.scrctl.android.NativeBridge
import org.scrctl.android.Point
import org.scrctl.android.VideoFrame
import uniffi.xdb_ffi.IosFrame
import uniffi.xdb_ffi.IosSession
import uniffi.xdb_ffi.IosTransport
import uniffi.xdb_ffi.iosListDevices
import java.io.File

internal data class IphoneState(
    val devices: List<NearbyDevice.Iphone> = emptyList(),
    val busy: Boolean = false,
    val canCancel: Boolean = false,
    val mirroring: Boolean = false,
    val hasFrame: Boolean = false,
    val message: String? = null,
    val pin: String? = null,
)

internal class IphoneController(private val context: Context) {
    private val mutableState = MutableStateFlow(IphoneState())
    val state = mutableState.asStateFlow()
    private val operations = Mutex()
    private val requestLock = Any()
    private var request: Pair<Long, Long>? = null
    private val input = MirrorTouches()

    fun queueTouch(slot: Int, point: Point, down: Boolean, move: Boolean) {
        input.add(MirrorTouch(slot, point, down, move))
    }

    fun cancel() {
        synchronized(requestLock) {
            request?.let { (runtime, client) -> NativeBridge.interrupt(runtime, client) }
        }
    }

    suspend fun discover() = operation { _, port -> refresh(port) }

    suspend fun pair() = operation { runtime, port ->
        request(runtime, "pair", JSONObject()
            .put("transport", "wifi")
            .put("display_brand", "scrctl")
            .put("timeout_ms", 120_000))
        refresh(port)
    }

    suspend fun prepare(device: NearbyDevice.Iphone) = operation { runtime, _ ->
        val cache = File(context.cacheDir, "ddi").apply { mkdirs() }
        request(runtime, "ddi.prepare", JSONObject()
            .put("udid", device.udid)
            .put("wifi", "auto")
            .put("cache_directory", cache.absolutePath))
        mutableState.value = mutableState.value.copy(message = context.getString(org.scrctl.android.gui.R.string.iphone_prepared))
    }

    @Volatile private var trafficSession: IosSession? = null
    fun trafficBytes() = trafficSession?.let { it.serviceReceived().toLong() to it.serviceSent().toLong() }

    suspend fun mirror(device: NearbyDevice.Iphone, onFrame: (VideoFrame) -> Boolean) = operation { _, port ->
        input.clear()
        val pixels = MirrorPixels()
        IosSession.open(port, device.udid, IosTransport.WIFI, true).use { session ->
            var failure: Throwable? = null
            try {
                trafficSession = session
                mutableState.value = mutableState.value.copy(mirroring = true, busy = false)
                var serial = 0uL
                while (true) {
                    currentCoroutineContext().ensureActive()
                    drainTouch(session)
                    val frame = session.nextFrame(serial, 24u) ?: continue
                    serial = frame.serial
                    if (onFrame(frame.toVideoFrame(pixels)) && !mutableState.value.hasFrame) {
                        mutableState.value = mutableState.value.copy(hasFrame = true)
                    }
                }
            } catch (error: Throwable) {
                failure = error
                throw error
            } finally {
                trafficSession = null
                input.clear()
                try {
                    session.shutdown()
                } catch (shutdownError: Exception) {
                    if (failure == null) throw shutdownError
                    failure.addSuppressed(shutdownError)
                }
            }
        }
    }

    private fun drainTouch(session: IosSession) {
        for (touch in input.take()) {
            session.touchContact(touch.slot.toUByte(), touch.point.x.toDouble(), touch.point.y.toDouble(), touch.down)
        }
    }

    private suspend fun operation(block: suspend (Long, UShort) -> Unit) = operations.withLock {
        withContext(Dispatchers.IO) {
            mutableState.value = mutableState.value.copy(busy = true, message = null)
            try {
                val directory = File(context.filesDir, "xdb").apply { mkdirs() }
                val runtime = NativeBridge.start(context, directory.absolutePath)
                AutoCloseable { NativeBridge.stop(runtime) }.use {
                    val port = NativeBridge.port(runtime)
                    check(port in 1..65535) { "XDB server did not report a valid port" }
                    currentCoroutineContext().ensureActive()
                    block(runtime, port.toUShort())
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.value = mutableState.value.copy(message = error.message ?: error.javaClass.simpleName)
            } catch (error: LinkageError) {
                mutableState.value = mutableState.value.copy(message = error.message ?: "Could not load XDB")
            } finally {
                mutableState.value = mutableState.value.copy(busy = false, canCancel = false, mirroring = false, hasFrame = false, pin = null)
            }
        }
    }

    private fun refresh(port: UShort) {
        val response = JSONObject(iosListDevices(port, IosTransport.WIFI, 3_000u))
        val array = response.getJSONArray("devices")
        val devices = (0 until array.length()).mapNotNull { index ->
            val item = array.getJSONObject(index)
            if (item.optString("pairing") != "record_present" &&
                item.optString("state") !in setOf("paired", "connected")) return@mapNotNull null
            val udid = item.optString("udid")
            if (udid.isBlank()) null else NearbyDevice.Iphone(
                udid, item.optString("name").replace(udid, "").trim().ifBlank { "iPhone" },
            )
        }.distinctBy { it.udid }
        val warnings = response.optJSONArray("warnings")
        val message = warnings?.let { list ->
            (0 until list.length()).joinToString("\n") { list.getString(it) }.ifBlank { null }
        }
        mutableState.value = mutableState.value.copy(devices = devices, message = message, pin = null)
    }

    private suspend fun request(runtime: Long, method: String, params: JSONObject) {
        val client = NativeBridge.connect(runtime) { raw ->
            runCatching {
                val event = JSONObject(raw)
                if (event.optString("event") == "pin") {
                    val pin = event.getJSONObject("data").getString("pin")
                    mutableState.value = mutableState.value.copy(pin = pin)
                }
            }
        }
        try {
            synchronized(requestLock) { request = runtime to client }
            currentCoroutineContext().ensureActive()
            mutableState.value = mutableState.value.copy(canCancel = true)
            val result = JSONObject(NativeBridge.request(runtime, client, method, params.toString()).json)
            if (!result.optBoolean("ok")) {
                val error = result.getJSONObject("error")
                error("${error.optString("code")}: ${error.optString("message")}")
            }
        } finally {
            synchronized(requestLock) { request = null }
            NativeBridge.close(runtime, client)
            mutableState.value = mutableState.value.copy(canCancel = false, pin = null)
        }
    }
}

private fun IosFrame.toVideoFrame(buffer: MirrorPixels): VideoFrame {
    val frameWidth = width.toInt()
    val frameHeight = height.toInt()
    val stride = rowPitch.toInt()
    val argb = buffer.unpack(pixels, frameWidth, frameHeight, stride)
    val bitmap = Bitmap.createBitmap(argb, frameWidth, frameHeight, Bitmap.Config.ARGB_8888)
    val panelWidth = displayWidth?.toInt()?.takeIf { it > 0 } ?: frameWidth
    val panelHeight = displayHeight?.toInt()?.takeIf { it > 0 } ?: frameHeight
    val rotation = orientation?.let { Geometry.rotation(it) }
        ?.takeIf { displayWidth != null && displayHeight != null }
    val geometry = Geometry(frameWidth, frameHeight, panelWidth, panelHeight, rotation)
    return VideoFrame(bitmap, geometry, 0)
}
