package org.scrctl.android.gui.session

/** Mode 7 is one HEVC prediction chain, not four independent video streams. */
internal class HpDesktop {
    companion object {
        const val WIDTH = 3840
        const val HEIGHT = 2160
        const val ROWS = 544
        fun bottom(strip: Int): Int {
            require(strip in 0..3)
            return HEIGHT - (strip + 1) * ROWS
        }
    }

    private var valid = 0
    private var dirty = false
    private var stamp: Int? = null
    val pending: Boolean get() = valid == 15 && dirty
    val complete: Boolean get() = valid == 15

    fun clear() {
        valid = 0
        dirty = false
        stamp = null
    }

    fun begin(stamp: Int): Boolean {
        val flush = this.stamp != stamp && pending
        this.stamp = stamp
        return flush
    }

    fun updated(strip: Int): Boolean {
        require(strip in 0..3)
        valid = valid or (1 shl strip)
        dirty = true
        return strip == 3 && pending
    }

    fun presented() { dirty = false }
}

internal fun hpPixel(offset: Float, extent: Int, pixels: Int) =
    (offset * pixels / extent.coerceAtLeast(1)).toInt().coerceIn(0, pixels - 1)
