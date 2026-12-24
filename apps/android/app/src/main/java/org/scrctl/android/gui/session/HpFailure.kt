package org.scrctl.android.gui.session

import android.content.Context
import org.scrctl.android.gui.R

internal enum class HpStage { Tunnel, Login, Stream, Decoder, Surface, Timeout, Closed }

internal class HpFailure(
    val stage: HpStage,
    val decoder: String? = null,
    val code: Int? = null,
    val format: HpHevcFormat? = null,
    val firstDecoder: String? = null,
) : Exception() {
    fun offer1080(size: String) = size !in listOf("720p","1080p") && stage in setOf(HpStage.Stream, HpStage.Decoder, HpStage.Surface, HpStage.Timeout)
    fun description(context: Context, size: String): String {
        val res = when (stage) {
            HpStage.Tunnel -> R.string.hp_error_tunnel
            HpStage.Login -> R.string.hp_error_login
            HpStage.Stream -> R.string.hp_error_stream
            HpStage.Decoder -> if (format?.chroma == 3 && size == "4k") R.string.hp_error_444 else R.string.hp_error_decoder
            HpStage.Surface -> R.string.hp_error_surface
            HpStage.Timeout -> R.string.hp_error_timeout
            HpStage.Closed -> R.string.session_status_disconnected
        }
        val decoders = listOfNotNull(firstDecoder, decoder).joinToString(" → ")
        val detail = listOfNotNull(
            format?.label,
            decoders.takeIf { it.isNotEmpty() },
            code?.let { "0x" + it.toUInt().toString(16) },
        ).joinToString(" · ")
        return context.getString(res, if (size.startsWith("fit")) context.getString(R.string.hp_fit) else size.replace("4k","4K")) + if (detail.isEmpty()) "" else "\n$detail"
    }
}
