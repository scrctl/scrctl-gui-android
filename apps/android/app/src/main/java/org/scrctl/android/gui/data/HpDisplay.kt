package org.scrctl.android.gui.data

/** Stored dimensions are points. The video and pointer use physical pixels. */
internal data class HpDisplay(val mode: String, val scale: Int, val width: Int, val height: Int) {
    fun encode() = if (scale == 1) mode else "$mode@$scale"

    fun resolve(w: Int, h: Int): HpDisplay {
        if (mode != "fit") return this
        // Small logical widths can make macOS silently substitute 800 × 600.
        // Allow oversampling on lower-density phones while bounding video size.
        val short = minOf(w, h).coerceAtLeast(1)
        val long = maxOf(w, h).coerceAtLeast(1)
        val limit = if (scale == 2) 2560.0 else 2160.0
        val ratio = minOf(maxOf(1.0, 720.0 * scale / short), limit / long, kotlin.math.sqrt(3145728.0 / short / long))
        fun points(px: Int) = ((px * ratio).toInt() / 16 * 16 / scale).coerceAtLeast(600)
        return HpDisplay(mode, scale, points(w), points(h))
    }

    companion object {
        val presets = mapOf("720p" to (1280 to 720), "1080p" to (1920 to 1080), "4k" to (3840 to 2160))
        fun parse(value: String): HpDisplay? {
            val mode = value.substringBefore('@')
            val scale = when (value.substringAfter('@',"1")) { "1" -> 1; "2" -> 2; else -> return null }
            if (mode == "fit") return HpDisplay(mode, scale, 0,0)
            val (w,h) = presets[mode] ?: run {
                if (!mode.matches(Regex("[0-9]{3,4}x[0-9]{3,4}"))) return null
                mode.substringBefore('x').toInt() to mode.substringAfter('x').toInt()
            }
            if (minOf(w, h) !in 320..2160/scale || maxOf(w, h) > 3840/scale ||
                w*scale%2 != 0 || h*scale%2 != 0) return null
            return HpDisplay(mode, scale, w, h)
        }
    }
}
