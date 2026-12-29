package org.scrctl.android.gui.session

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import uniffi.rfb_ffi.RemoteSession as NativeSession

/** Android PCM_16BIT consumes native-endian signed samples (little-endian on Android ABIs). */
internal data class SpicePcmFormat(val rate: Int, val channels: Int) {
    init {
        require(rate in 4_000..192_000 && channels in 1..2)
    }

    fun accepts(bytes: Int) = bytes > 0 && bytes % (2 * channels) == 0

    fun createTrack(bufferMs: Int = 40): AudioTrack {
        val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minimum = AudioTrack.getMinBufferSize(rate, mask, encoding)
        check(minimum > 0)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(encoding).build(),
            )
            .setBufferSizeInBytes(maxOf(minimum, rate * bufferMs / 1000 * channels * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }
}

private fun AudioTrack.releasePlayback() {
    try {
        if (state == AudioTrack.STATE_INITIALIZED) {
            pause()
            flush()
        }
    } finally {
        release()
    }
}

internal suspend fun playGuestAudio(session: NativeSession) = withContext(Dispatchers.IO) {
    try {
        session.enableSpiceAudio(true)
        // Keep shutdown independent of a suspended read. Disabling the channel wakes that read.
        val receiver = launch {
            var track: AudioTrack? = null
            var format: SpicePcmFormat? = null
            try {
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val packet = session.nextSpiceAudio() ?: break
                    val next = SpicePcmFormat(packet.sampleRate.toInt(), packet.channels.toInt())
                    require(next.accepts(packet.pcm.size))
                    if (format != next) {
                        track?.releasePlayback()
                        track = null
                        track = next.createTrack()
                        track.play()
                        format = next
                    }
                    val output = checkNotNull(track)
                    var offset = 0
                    while (offset < packet.pcm.size) {
                        currentCoroutineContext().ensureActive()
                        val n = output.write(packet.pcm, offset, packet.pcm.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                        check(n >= 0)
                        if (n == 0) delay(4) else offset += n
                    }
                }
            } finally {
                track?.releasePlayback()
            }
        }
        receiver.join()
    } finally {
        withContext(NonCancellable) {
            withTimeoutOrNull(2_000) { session.enableSpiceAudio(false) }
        }
    }
}
