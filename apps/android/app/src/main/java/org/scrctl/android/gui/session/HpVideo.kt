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
    if (width != HpDesktop.WIDTH) {
        decodeHp(surface, width, height, null, visible)
        return
    }
    check(height == HpDesktop.HEIGHT)
    Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { thread ->
        withContext(thread) {
            HpCompositor().use { gpu ->
                decodeHp(gpu.setup(surface), width, HpDesktop.ROWS, gpu, visible)
            }
        }
    }
}

private data class StripOutput(val strip: Int, val stamp: Int)

private suspend fun HpSession.decodeHp(surface: Surface, width: Int, height: Int, gpu: HpCompositor?,
    visible: suspend (Boolean) -> Unit) {
    val pending = mutableMapOf<Long, StripOutput>()
    var pts = 0L
    var generation = 0L
    var lastOutput = 0L
    val info = MediaCodec.BufferInfo()
    var codec: MediaCodec? = null
    var config: ByteArray? = null
    var lane: HpRtp? = null
    var shown = false
    var lastPacket = 0L
    var feedbackDue = 0L
    var deadline = SystemClock.elapsedRealtime() + 35000
    var pollingUntil = 0L

    suspend fun resetIfLost() {
        val current = lane ?: return
        if (generation == current.generation) return
        generation = current.generation
        pending.clear()
        gpu?.clear()
        if (shown) {
            shown = false
            visible(false)
            deadline = SystemClock.elapsedRealtime() + 15000
        }
    }

    suspend fun presented() {
        if (!shown && lane?.waiting == false) {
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
                if (gpu == null || gpu.accept(tag.strip, tag.stamp)) presented()
            }
        }
    }

    try {
        while (surface.isValid) {
            currentCoroutineContext().ensureActive()
            val poll = SystemClock.elapsedRealtime() < pollingUntil
            val event = nextEvent(if (poll) 5u else 75u) ?: return
            val now = SystemClock.elapsedRealtime()
            when (event) {
                is HpEvent.Ready -> {
                    check(event.tiled == (gpu != null) && lane == null)
                    lane = HpRtp(event.ssrc, event.payload, event.tiled)
                    feedbackDue = now + 300
                }
                is HpEvent.Video -> {
                    lastPacket = now
                    val stream = checkNotNull(lane)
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
                            val decoder = MediaCodec.createDecoderByType("video/hevc")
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
                is HpEvent.Idle -> if (now - lastPacket > 200) lane?.expire()
                is HpEvent.Clipboard -> Unit
            }
            resetIfLost()
            if (lane?.let { it.waiting || gpu?.complete == false } == true) {
                if (now >= feedbackDue) {
                    check(submit(byteArrayOf(4, 0, 0, 0, 0, 0, 0, 0)))
                    feedbackDue = now + 500
                }
            }
            drain()
            if (gpu?.pending == true && pending.isEmpty() && now - lastOutput >= 10) {
                gpu.present()
                presented()
            }
            check(shown || now < deadline)
        }
    } finally {
        codec?.release()
    }
}
