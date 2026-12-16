package org.scrctl.android.gui.session

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.SystemClock
import android.view.Surface
import java.nio.ByteBuffer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import uniffi.rfb_ffi.HpEvent
import uniffi.rfb_ffi.HpSession

/** Feed Annex B access units to a surface decoder. Pixel buffers stay out of the JVM. */
internal suspend fun HpSession.renderHp(surface: Surface, width: Int, height: Int, visible: suspend (Boolean) -> Unit) {
    val info = MediaCodec.BufferInfo()
    var codec: MediaCodec? = null
    var config: ByteArray? = null
    var lane: HpRtp? = null
    var shown = false
    var lastPacket = 0L
    var feedbackDue = 0L
    var deadline = SystemClock.elapsedRealtime() + 35000
    var pollingUntil = 0L

    suspend fun drain() {
        val active = codec ?: return
        while (true) {
            val index = active.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (index < 0) break
            val frame = info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
            active.releaseOutputBuffer(index, frame)
            if (frame && !shown && lane?.waiting == false) {
                shown = true
                visible(true)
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
                    check(!event.tiled && lane == null)
                    lane = HpRtp(event.ssrc, event.payload)
                    feedbackDue = now + 300
                }
                is HpEvent.Video -> {
                    lastPacket = now
                    val stream = checkNotNull(lane)
                    val frame = stream.accept(event.packet)
                    if (frame != null) {
                        if (!frame.config.contentEquals(config)) {
                            check(frame.sync)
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
                        val index = decoder.dequeueInputBuffer(5000)
                        if (index < 0) stream.lost() else {
                            val buffer = checkNotNull(decoder.getInputBuffer(index))
                            buffer.clear()
                            check(frame.bytes.size <= buffer.remaining())
                            buffer.put(frame.bytes)
                            decoder.queueInputBuffer(index, 0, frame.bytes.size, System.nanoTime() / 1000, 0)
                            pollingUntil = now + 100
                        }
                    }
                }
                is HpEvent.Idle -> if (now - lastPacket > 200) lane?.expire()
                is HpEvent.Clipboard -> Unit
            }
            if (lane?.waiting == true) {
                if (shown) {
                    shown = false
                    visible(false)
                    deadline = now + 15000
                }
                if (now >= feedbackDue) {
                    check(submit(byteArrayOf(4, 0, 0, 0, 0, 0, 0, 0)))
                    feedbackDue = now + 500
                }
            }
            drain()
            check(shown || now < deadline)
        }
    } finally {
        codec?.release()
    }
}
