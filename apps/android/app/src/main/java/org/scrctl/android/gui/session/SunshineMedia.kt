package org.scrctl.android.gui.session

import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import uniffi.rfb_ffi.GsEvent
import uniffi.rfb_ffi.GsSession

internal class SunshineDecoderFailure : Exception()

/** One decoder per live Surface. Full compressed frames go straight to Android's surface decoder. */
private class SunshineDecoder(
    private val stream: GsEvent.Ready,
    private val fps: Int,
    private val state: SunshineVideoState,
) : AutoCloseable {
    private val info = MediaCodec.BufferInfo()
    private var codec: MediaCodec? = null
    private var parameters: SunshineCsd? = null

    private fun start(surface: Surface, config: SunshineCsd) {
        val mime = if (stream.hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val format = MediaFormat.createVideoFormat(mime, stream.width.toInt(), stream.height.toInt())
        format.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(format)
        val active = if (name == null) MediaCodec.createDecoderByType(mime) else MediaCodec.createByCodecName(name)
        codec = active
        if (Build.VERSION.SDK_INT >= 30 && active.codecInfo.getCapabilitiesForType(mime)
                .isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)) {
            format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        }
        format.setInteger(MediaFormat.KEY_PRIORITY, 0)
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4 * 1024 * 1024)
        format.setByteBuffer("csd-0", ByteBuffer.wrap(config.first))
        config.second?.let { format.setByteBuffer("csd-1", ByteBuffer.wrap(it)) }
        active.configure(format, surface, null, 0)
        active.start()
    }

    fun submit(surface: Surface, frame: GsEvent.Video) {
        if (state.needsSync && !frame.keyframe) return
        if (frame.keyframe) {
            val next = SunshineCsd.read(frame.data, stream.hevc)
            if (next != null && parameters?.matches(next) != true) {
                close()
                state.reset()
                parameters = next
            }
            if (codec == null) start(surface, checkNotNull(parameters))
        }
        val active = codec ?: return // Drop inter pictures until a complete sync frame.
        val deadline = SystemClock.elapsedRealtime() + 32
        var index: Int
        do {
            index = active.dequeueInputBuffer(3_000)
            if (index >= 0) break
            drain()
        } while (SystemClock.elapsedRealtime() < deadline)
        check(index >= 0)
        val buffer = checkNotNull(active.getInputBuffer(index))
        buffer.clear()
        check(frame.data.isNotEmpty() && frame.data.size <= buffer.remaining())
        buffer.put(frame.data)
        val pts = state.submitted(SystemClock.elapsedRealtime(), frame.ptsUs)
        val flags = if (frame.keyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
        active.queueInputBuffer(index, 0, frame.data.size, pts, flags)
    }

    fun drain() {
        val active = codec ?: return
        while (true) {
            val index = active.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (index < 0) return
            val picture = info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 &&
                state.output(info.presentationTimeUs)
            active.releaseOutputBuffer(index, picture)
        }
    }

    override fun close() {
        val old = codec
        codec = null
        runCatching { old?.release() }
    }
}

/** Start once, after enough actual writes, even if the device reports a larger buffer. */
internal class SunshineAudioPrimer(format: SpicePcmFormat, capacityFrames: Int) {
    companion object {
        const val BUFFER_MS = 60
    }

    private var remaining = minOf(capacityFrames, format.rate * BUFFER_MS / 1000) * format.channels * 2

    fun shouldStart(written: Int): Boolean {
        if (remaining <= 0) return false
        // Backpressure before play() can only clear once the device starts consuming.
        remaining = if (written == 0) 0 else remaining - written
        return remaining <= 0
    }
}

/** Keep PCM writes out of the single video/event reader and cap queued audio on slow devices. */
private class SunshineAudio(scope: CoroutineScope) : AutoCloseable {
    // Accept a burst of up to 100 ms of 5 ms packets without blocking video.
    private val packets = Channel<ByteArray>(20, BufferOverflow.DROP_OLDEST)
    private val format = SpicePcmFormat(48_000, 2)
    private val playback = scope.launch {
        var track: AudioTrack? = null
        try {
            val output = format.createTrack(bufferMs = SunshineAudioPrimer.BUFFER_MS)
            track = output
            val primer = SunshineAudioPrimer(format, output.bufferSizeInFrames)
            for (pcm in packets) {
                var offset = 0
                while (offset < pcm.size) {
                    ensureActive()
                    val written = output.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                    check(written >= 0)
                    offset += written
                    if (primer.shouldStart(written)) output.play()
                    if (written == 0) delay(2)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Audio output can disappear independently of the video or control channels.
            android.util.Log.w("ScrctlSunshine", "Audio playback unavailable")
        } finally {
            packets.cancel()
            track?.let {
                runCatching {
                    it.pause()
                    it.flush()
                }
                it.release()
            }
        }
    }

    fun submit(pcm: ByteArray) {
        if (format.accepts(pcm.size)) packets.trySend(pcm)
    }

    override fun close() {
        playback.cancel()
        packets.cancel()
    }
}

/** One IO worker owns nextEvent and the decoder. Never restart the stream for a view resize. */
internal suspend fun GsSession.receiveSunshine(
    fps: Int,
    output: () -> Surface?,
    audioEnabled: () -> Boolean,
    picture: suspend (Surface?, GsEvent.Ready) -> Unit,
): String = coroutineScope {
    val state = SunshineVideoState()
    var stream: GsEvent.Ready? = null
    var decoder: SunshineDecoder? = null
    var surface: Surface? = null
    var displayed: Surface? = null
    var audio: SunshineAudio? = null
    var failures = 0
    var pollingUntil = 0L
    var deadline = SystemClock.elapsedRealtime() + 35_000
    suspend fun display(next: Surface?, now: Long) {
        if (displayed === next) return
        displayed = next
        if (next == null) deadline = now + 20_000 else failures = 0
        picture(next, checkNotNull(stream))
    }

    try {
        while (isActive) {
            val event = nextEvent(if (SystemClock.elapsedRealtime() < pollingUntil) 4u else 50u)
            ensureActive()
            val now = SystemClock.elapsedRealtime()
            if (event is GsEvent.Closed) {
                display(null, now)
                return@coroutineScope event.reason
            }
            val target = output()?.takeIf { it.isValid }
            if (surface !== target) {
                display(null, now)
                decoder?.close()
                surface = target
                // A destroyed Surface loses local references, even when Core has not lost packets.
                state.reset(now.takeIf { target != null && stream != null })
                deadline = now + 35_000
            }
            val audible = audioEnabled()
            if (!audible) {
                audio?.close()
                audio = null
            }
            when (event) {
                is GsEvent.Ready -> {
                    check(event.width in 2u..3840u && event.height in 2u..3840u)
                    display(null, now)
                    stream = event
                    decoder?.close()
                    decoder = SunshineDecoder(event, fps, state)
                    state.reset()
                    deadline = now + 20_000
                }
                is GsEvent.InputPaused -> {
                    // Reopening a slow hardware codec on every network gap can repeatedly
                    // overflow Core's short queue. Keep it warm and fence out old outputs.
                    if (event.paused) display(null, now)
                    state.pause(event.paused)
                }
                is GsEvent.Audio -> if (audible) {
                    val player = audio ?: SunshineAudio(this).also { audio = it }
                    player.submit(event.pcm)
                }
                else -> Unit
            }
            val active = decoder
            if (target != null && active != null) {
                try {
                    active.drain()
                    if (event is GsEvent.Video) {
                        active.submit(target, event)
                        pollingUntil = now + 100
                        active.drain()
                    }
                    check(!state.stalled(now))
                } catch (_: Exception) {
                    display(null, now)
                    active.close()
                    state.reset(now)
                    if (output() === target && target.isValid && ++failures >= 3) throw SunshineDecoderFailure()
                }
                if (state.requestDue(now)) requestIdr()
            }
            display(target?.takeIf { state.canControl }, now)
            if (displayed == null && now >= deadline) {
                if (failures > 0) throw SunshineDecoderFailure()
                error("No video output")
            }
        }
        throw CancellationException()
    } finally {
        audio?.close()
        decoder?.close()
    }
}
