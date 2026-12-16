package org.scrctl.android.gui.session

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.SystemClock
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import uniffi.rfb_ffi.HpEvent
import uniffi.rfb_ffi.HpSession

/** Feed Annex B access units to a surface decoder. Pixel buffers stay out of the JVM. */
internal suspend fun HpSession.renderHp(surface: Surface, width: Int, height: Int, visible: suspend (Boolean) -> Unit) {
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
    if (start.tiled != (width == HpDesktop.WIDTH)) throw HpFailure(HpStage.Stream)
    if (width != HpDesktop.WIDTH) {
        decodeHp(surface, width, height, null, start, null, visible)
        return
    }
    check(height == HpDesktop.HEIGHT)
    Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { thread ->
        withContext(thread) {
            suspend fun tiled(name: String?) {
                HpCompositor().use { gpu ->
                    val input = composeFrame { gpu.setup(surface) }
                    decodeHp(input, width, HpDesktop.ROWS, gpu, start, name, visible)
                }
            }
            try {
                tiled(null)
            } catch (failure: HpFailure) {
                if (failure.stage != HpStage.Decoder) throw failure
                ensureActive()
                val alternative = runCatching {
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

private data class StripOutput(val strip: Int, val stamp: Int)

private suspend fun HpSession.decodeHp(surface: Surface, width: Int, height: Int, gpu: HpCompositor?,
    start: HpEvent.Ready, preferred: String?,
    visible: suspend (Boolean) -> Unit) {
    val pending = mutableMapOf<Long, StripOutput>()
    var pts = 0L
    var generation = 0L
    var lastOutput = 0L
    val info = MediaCodec.BufferInfo()
    var codec: MediaCodec? = null
    var config: ByteArray? = null
    val lane = HpRtp(start.ssrc, start.payload, start.tiled)
    var decoderName = preferred
    var shown = false
    var lastPacket = 0L
    var feedbackDue = 0L
    var deadline = SystemClock.elapsedRealtime() + 35000
    var pollingUntil = 0L

    suspend fun resetIfLost() {
        val current = lane
        if (generation == current.generation) return
        generation = current.generation
        pending.clear()
        composeFrame { gpu?.clear() }
        if (shown) {
            shown = false
            visible(false)
            deadline = SystemClock.elapsedRealtime() + 15000
        }
    }

    suspend fun presented() {
        if (!shown && !lane.waiting) {
            shown = true
            visible(true)
        }
    }

    suspend fun drain() {
        val active = codec ?: return
        while (true) {
            val index = active.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (gpu != null) {
                    val output = active.outputFormat
                    check(output.getInteger(MediaFormat.KEY_WIDTH) == width &&
                        output.getInteger(MediaFormat.KEY_HEIGHT) == height)
                }
                continue
            }
            if (index < 0) break
            val frame = info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
            val tag = if (frame) pending.remove(info.presentationTimeUs) else null
            active.releaseOutputBuffer(index, tag != null)
            if (tag != null) {
                lastOutput = SystemClock.elapsedRealtime()
                if (gpu == null || composeFrame { gpu.accept(tag.strip, tag.stamp) }) presented()
            }
        }
    }

    try {
        while (surface.isValid) {
            currentCoroutineContext().ensureActive()
            val poll = SystemClock.elapsedRealtime() < pollingUntil
            val event = nextEvent(if (poll) 5u else 75u) ?: throw HpFailure(HpStage.Closed)
            val now = SystemClock.elapsedRealtime()
            when (event) {
                is HpEvent.Ready -> throw HpFailure(HpStage.Stream)
                is HpEvent.Video -> {
                    lastPacket = now
                    val stream = lane
                    val frame = stream.accept(event.packet)
                    resetIfLost()
                    if (frame != null) {
                        if (!frame.config.contentEquals(config)) {
                            check(frame.sync)
                            pending.clear()
                            codec?.release()
                            codec = null
                            val format = MediaFormat.createVideoFormat("video/hevc", width, height)
                            format.setByteBuffer("csd-0", ByteBuffer.wrap(frame.config))
                            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4 * 1024 * 1024)
                            val decoder = if (preferred == null) MediaCodec.createDecoderByType("video/hevc")
                                else MediaCodec.createByCodecName(preferred)
                            decoderName = decoder.name
                            codec = decoder
                            decoder.configure(format, surface, null, 0)
                            decoder.start()
                            config = frame.config
                        }
                        val decoder = checkNotNull(codec)
                        drain()
                        val index = decoder.dequeueInputBuffer(5000)
                        if (index < 0) stream.lost() else {
                            val buffer = checkNotNull(decoder.getInputBuffer(index))
                            buffer.clear()
                            check(frame.bytes.size <= buffer.remaining())
                            buffer.put(frame.bytes)
                            pts = maxOf(pts + 1, System.nanoTime() / 1000)
                            check(pending.size < 64)
                            pending[pts] = StripOutput(frame.strip, frame.desktop)
                            decoder.queueInputBuffer(index, 0, frame.bytes.size, pts, 0)
                            pollingUntil = now + 100
                        }
                    }
                }
                is HpEvent.Idle -> if (now - lastPacket > 200) lane.expire()
                is HpEvent.Clipboard -> Unit
            }
            resetIfLost()
            if (lane.waiting || gpu?.complete == false) {
                if (now >= feedbackDue) {
                    if (!submit(byteArrayOf(4, 0, 0, 0, 0, 0, 0, 0))) throw HpFailure(HpStage.Closed)
                    feedbackDue = now + 500
                }
            }
            drain()
            if (gpu?.pending == true && pending.isEmpty() && now - lastOutput >= 10) {
                composeFrame { gpu.present() }
                presented()
            }
            if (!shown && now >= deadline) throw HpFailure(HpStage.Timeout)
        }
        throw HpFailure(HpStage.Surface)
    } catch (error: Exception) {
        if (error is HpFailure || error is kotlinx.coroutines.CancellationException) throw error
        throw HpFailure(HpStage.Decoder, decoderName, (error as? MediaCodec.CodecException)?.errorCode)
    } finally {
        runCatching { codec?.release() }
    }
}
