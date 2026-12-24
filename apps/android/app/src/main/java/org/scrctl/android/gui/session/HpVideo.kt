package org.scrctl.android.gui.session

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.SystemClock
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import uniffi.rfb_ffi.HpEvent
import uniffi.rfb_ffi.HpSession

/** Debug-only A/B test. Read the local choice only when opening a decoder.
 * Never trigger a refresh or persist any image or compressed video data. */
internal class HpDecoderProbe(
    private val software: java.io.File,
    private val updates: java.util.concurrent.atomic.AtomicLong,
) {
    private var baseline = updates.get()
    private var decoded = 0L

    fun codec(): String? = if (software.isFile) "c2.android.hevc.decoder" else null

    fun output() { decoded++ }

    fun report(name: String?) {
        val current = updates.get()
        android.util.Log.i("ScrctlHP", "decoder=$name decoded=$decoded textureUpdates=${current - baseline}")
        decoded = 0
        baseline = current
    }
}

/** Feed Annex B access units to a surface decoder. Pixel buffers stay out of the JVM. */
internal suspend fun HpSession.renderHp(surface: Surface, width: Int, height: Int, refresh: AtomicBoolean, probe: HpDecoderProbe?, dimensions: suspend (Int,Int) -> Unit, visible: suspend (Boolean) -> Unit) {
    val until = SystemClock.elapsedRealtime() + 35000
    var ready: HpEvent.Ready? = null
    while (ready == null) {
        currentCoroutineContext().ensureActive()
        if (SystemClock.elapsedRealtime() >= until) throw HpFailure(HpStage.Login)
        when (val event = nextEvent(75u)) {
            null -> throw HpFailure(HpStage.Login)
            is HpEvent.Ready -> ready = event
            is HpEvent.Idle -> Unit
            else -> throw HpFailure(HpStage.Stream)
        }
    }
    val start = ready
    if (start.tiled && (width != HpDesktop.WIDTH || height != HpDesktop.HEIGHT)) throw HpFailure(HpStage.Stream)
    if (!start.tiled) {
        var stream: HpEvent.Ready = start
        while (true) {
            stream = decodeHp(surface, width, height, null, stream, null, refresh, probe, dimensions, visible)
            if (stream.tiled) throw HpFailure(HpStage.Stream)
            visible(false)
        }
    }
    check(height == HpDesktop.HEIGHT)
    Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { thread ->
        withContext(thread) {
            var stream: HpEvent.Ready = start
            suspend fun tiled(name: String?) {
                while (true) {
                    stream = HpCompositor().use { gpu ->
                        val input = composeFrame { gpu.setup(surface) }
                        decodeHp(input, width, HpDesktop.ROWS, gpu, stream, name, refresh, null, dimensions, visible)
                    }
                    if (!stream.tiled) throw HpFailure(HpStage.Stream)
                    visible(false)
                }
            }
            try {
                tiled(null)
            } catch (failure: HpFailure) {
                if (failure.stage != HpStage.Decoder) throw failure
                ensureActive()
                val alternative = if (HpSoftware.supports(failure.format)) HpSoftware.NAME else runCatching {
                    android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos
                        .firstOrNull { info ->
                            !info.isEncoder && info.name != failure.decoder &&
                                (if (android.os.Build.VERSION.SDK_INT >= 29) info.isSoftwareOnly
                                else info.name.startsWith("OMX.google.") || info.name.startsWith("c2.android.")) &&
                                info.supportedTypes.any { it.equals("video/hevc", true) }
                        }?.name
                }.getOrNull() ?: throw failure
                visible(false)
                android.util.Log.w("ScrctlHP", "HEVC ${failure.decoder} (${failure.code}), retrying $alternative")
                if (!submit(byteArrayOf(4,0,0,0,0,0,0,0))) throw HpFailure(HpStage.Closed)
                try {
                    tiled(alternative)
                } catch (retry: HpFailure) {
                    if (retry.stage == HpStage.Timeout) throw failure
                    if (retry.stage == HpStage.Decoder) {
                        throw HpFailure(HpStage.Decoder, retry.decoder, retry.code,
                            retry.format ?: failure.format, failure.decoder)
                    }
                    throw retry
                }
            }
        }
    }
}

private inline fun <T> composeFrame(block: () -> T): T = try {
    block()
} catch (error: Exception) {
    if (error is kotlinx.coroutines.CancellationException) throw error
    throw HpFailure(HpStage.Surface)
}

private data class StripOutput(val strip: Int, val stamp: Int, val reference: Boolean, val sync: Boolean, val anchorOrder: Int?)

private suspend fun HpSession.decodeHp(surface: Surface, width: Int, height: Int, gpu: HpCompositor?,
    start: HpEvent.Ready, preferred: String?, refresh: AtomicBoolean, probe: HpDecoderProbe?, dimensions: suspend (Int,Int) -> Unit,
    visible: suspend (Boolean) -> Unit): HpEvent.Ready {
    val pending = mutableMapOf<Long, StripOutput>()
    var pts = 0L
    var generation = 0L
    var inputTimeouts = 0L
    var largestFrame = 0
    var lastOutput = 0L
    val info = MediaCodec.BufferInfo()
    var codec: MediaCodec? = null
    var software: HpSoftware.Decoder? = null
    var config: ByteArray? = null
    val lane = HpRtp(start.ssrc, start.payload, start.tiled)
    var decoderName = preferred
    var shown = false
    var lastPacket = 0L
    val recovery = HpVideoRecovery()
    var deadline = SystemClock.elapsedRealtime() + 35000
    var pollingUntil = 0L

    suspend fun resetIfLost() {
        val current = lane
        if (generation == current.generation) return
        generation = current.generation
        // Abandon the old reference chain, even when the next IDR has identical CSD.
        // Reconfigure lazily so repeated gaps do not create codecs while waiting.
        val hadDecoder = config != null
        codec?.release()
        codec = null
        software?.close()
        software = null
        config = null
        if (hadDecoder) {
            probe?.report(decoderName)
            android.util.Log.i("ScrctlHP", "Discarded HEVC references: missingTotal=${lane.missingPackets} inputTimeouts=$inputTimeouts largestFrame=$largestFrame pending=${pending.size}")
            pending.entries.firstOrNull()?.let { (timestamp, output) ->
                val age = (System.nanoTime() / 1000 - timestamp) / 1000
                android.util.Log.i("ScrctlHP", "Oldest pending ageMs=$age reference=${output.reference} sync=${output.sync} lastOutputMs=${SystemClock.elapsedRealtime() - lastOutput}")
            }
            largestFrame = 0
        }
        pending.clear()
        recovery.resetDecoder()
        composeFrame { gpu?.clear() }
        if (shown) {
            shown = false
            visible(false)
            deadline = SystemClock.elapsedRealtime() + 15000
        }
    }

    suspend fun presented() {
        if (!shown && !lane.waiting) {
            android.util.Log.i("ScrctlHP", "HEVC picture ready")
            shown = true
            visible(true)
        }
    }

    fun acknowledge(tag: StripOutput) {
        val order = tag.anchorOrder ?: return
        // Optional: dropping a receipt under input backpressure is harmless.
        submit(byteArrayOf(7, 0, 0, 0, 0, 0, (order ushr 8).toByte(), order.toByte()))
    }

    suspend fun drain() {
        software?.let { decoder ->
            while (true) {
                val timestamp = decoder.pop()
                if (timestamp == 0L) return
                val tag = checkNotNull(pending.remove(timestamp))
                lastOutput = SystemClock.elapsedRealtime()
                if (composeFrame { checkNotNull(gpu).accept(tag.strip, tag.stamp) }) presented()
                acknowledge(tag)
            }
        }
        val active = codec ?: return
        while (true) {
            val index = active.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val output = active.outputFormat
                if (gpu == null) {
                    fun edge(key: String, fallback: Int) = if (output.containsKey(key)) output.getInteger(key) else fallback
                    val w = edge("crop-right", output.getInteger(MediaFormat.KEY_WIDTH)-1) - edge("crop-left",0) + 1
                    val h = edge("crop-bottom", output.getInteger(MediaFormat.KEY_HEIGHT)-1) - edge("crop-top",0) + 1
                    check(w in 1..3840 && h in 1..3840 && minOf(w,h) <= 2160)
                    android.util.Log.i("ScrctlHP", "Output ${w}x$h")
                    dimensions(w,h)
                } else {
                    check(output.getInteger(MediaFormat.KEY_WIDTH) == width &&
                        output.getInteger(MediaFormat.KEY_HEIGHT) == height)
                }
                continue
            }
            if (index < 0) break
            val frame = info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
            val tag = if (frame) pending.remove(info.presentationTimeUs) else null
            if (tag == null) {
                active.releaseOutputBuffer(index, false)
            } else {
                lastOutput = SystemClock.elapsedRealtime()
                if (gpu == null) {
                    // A decoded sync picture supersedes all older references.
                    if (tag.sync) pending.keys.removeAll { it < info.presentationTimeUs }
                    val oldest = pending.entries.firstOrNull { it.value.reference }?.key
                    if (recovery.output(lastOutput, info.presentationTimeUs, oldest)) {
                        android.util.Log.w("ScrctlHP", "HEVC reference output skipped pending=${pending.size}")
                        active.releaseOutputBuffer(index, false)
                        lane.lost()
                        return
                    }
                }
                active.releaseOutputBuffer(index, true)
                probe?.output()
                if (gpu == null || composeFrame { gpu.accept(tag.strip, tag.stamp) }) presented()
                acknowledge(tag)
            }
        }
    }

    try {
        while (surface.isValid) {
            currentCoroutineContext().ensureActive()
            if (refresh.getAndSet(false)) {
                lane.lost()
                resetIfLost()
                if (!submit(byteArrayOf(10, 0, 0, 0, 0, 0, 0, 0))) throw HpFailure(HpStage.Closed)
                recovery.refreshSent(SystemClock.elapsedRealtime())
                android.util.Log.i("ScrctlHP", "Manual picture refresh")
            }
            val poll = SystemClock.elapsedRealtime() < pollingUntil
            val event = nextEvent(if (poll) 5u else 75u) ?: throw HpFailure(HpStage.Closed)
            val now = SystemClock.elapsedRealtime()
            when (event) {
                is HpEvent.Ready -> return event
                is HpEvent.Video -> {
                    lastPacket = now
                    val stream = lane
                    val frame = stream.accept(event.packet)
                    resetIfLost()
                    if (frame != null) {
                        largestFrame = maxOf(largestFrame, frame.bytes.size)
                        if (!frame.config.contentEquals(config)) {
                            check(frame.sync)
                            pending.clear()
                            recovery.resetDecoder()
                            codec?.release()
                            codec = null
                            lane.format?.let { summary ->
                                android.util.Log.i("ScrctlHP", "HEVC input: ${summary.label}")
                            }
                            if (preferred == HpSoftware.NAME) {
                                check(HpSoftware.supports(lane.format))
                                software?.close()
                                software = HpSoftware.Decoder(surface)
                            } else {
                                val format = MediaFormat.createVideoFormat("video/hevc", lane.format?.width ?: width, lane.format?.height ?: height)
                                format.setByteBuffer("csd-0", ByteBuffer.wrap(frame.config))
                                format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4 * 1024 * 1024)
                                val selected = preferred ?: probe?.codec()
                                val decoder = if (selected == null) MediaCodec.createDecoderByType("video/hevc")
                                    else MediaCodec.createByCodecName(selected)
                                decoderName = decoder.name
                                codec = decoder
                                decoder.configure(format, surface, null, 0)
                                decoder.start()
                                if (probe != null) android.util.Log.i("ScrctlHP", "Opened decoder=$decoderName")
                            }
                            config = frame.config
                        }
                        drain()
                        if (lane.waiting) { resetIfLost(); continue }
                        val native = software
                        val decoder = codec
                        var index = -1
                        if (decoder != null) {
                            // In 4K four strips can fill all input slots before the next poll.
                            val until = SystemClock.elapsedRealtime() + 40
                            do {
                                currentCoroutineContext().ensureActive()
                                index = decoder.dequeueInputBuffer(5000)
                                if (index >= 0) break
                                drain()
                            } while (!lane.waiting && SystemClock.elapsedRealtime() < until)
                        }
                        if (lane.waiting) { resetIfLost(); continue }
                        if (pending.size >= 64) {
                            android.util.Log.w("ScrctlHP", "HEVC pending queue full")
                            stream.lost()
                        } else if (native == null && index < 0) {
                            inputTimeouts++
                            stream.lost()
                        } else {
                            pts = maxOf(pts + 1, System.nanoTime() / 1000)
                            pending[pts] = StripOutput(frame.strip, frame.desktop, frame.reference, frame.sync, frame.anchorOrder)
                            if (native != null) {
                                native.push(frame, pts)
                            } else {
                                checkNotNull(decoder)
                                val buffer = checkNotNull(decoder.getInputBuffer(index))
                                buffer.clear()
                                check(frame.bytes.size <= buffer.remaining())
                                buffer.put(frame.bytes)
                                decoder.queueInputBuffer(index, 0, frame.bytes.size, pts,
                                    if (frame.sync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                            }
                            if (gpu == null) recovery.submitted(SystemClock.elapsedRealtime())
                            pollingUntil = now + 100
                        }
                    }
                }
                is HpEvent.Idle -> if (now - lastPacket > 200) lane.expire()
                is HpEvent.Clipboard -> Unit
            }
            resetIfLost()
            drain()
            if (gpu?.pending == true && pending.isEmpty() && now - lastOutput >= 10) {
                composeFrame { gpu.present() }
                presented()
            }
            val checkedAt = SystemClock.elapsedRealtime()
            if (recovery.stalled(checkedAt)) {
                android.util.Log.w("ScrctlHP", "HEVC output stalled pending=${pending.size}")
                lane.lost()
            }
            resetIfLost()
            recovery.feedback(checkedAt, lane.waiting || gpu?.complete == false,
                lane.waiting && generation > 0, event is HpEvent.Video) {
                val sent = submit(byteArrayOf(4, 0, 0, 0, 0, 0, 0, 0))
                if (sent) android.util.Log.d("ScrctlHP", "Requested key frame")
                sent
            }
            if (!shown && now >= deadline) throw HpFailure(HpStage.Timeout)
        }
        throw HpFailure(HpStage.Surface)
    } catch (error: Exception) {
        if (error is HpFailure || error is kotlinx.coroutines.CancellationException) throw error
        throw HpFailure(HpStage.Decoder, decoderName, (error as? MediaCodec.CodecException)?.errorCode, lane.format)
    } finally {
        software?.close()
        runCatching { codec?.release() }
    }
}
