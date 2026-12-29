package org.scrctl.android.gui.data

import android.media.MediaCodecList
import android.media.MediaFormat

internal object SunshineDecoders {
    private val decoders by lazy {
        runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isEncoder }
        }.getOrDefault(emptyList())
    }

    val avc by lazy { decoders.any { MediaFormat.MIMETYPE_VIDEO_AVC in it.supportedTypes } }

    fun hevc(profile: SunshineProfile): Boolean = decoders.any { decoder ->
        val mime = MediaFormat.MIMETYPE_VIDEO_HEVC
        mime in decoder.supportedTypes && runCatching {
            decoder.getCapabilitiesForType(mime).videoCapabilities?.areSizeAndRateSupported(
                profile.width, profile.height, profile.fps.toDouble(),
            ) == true
        }.getOrDefault(false)
    }
}
