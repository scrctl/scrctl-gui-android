package org.scrctl.android.gui.session

internal val PixelBounds.width get() = right - left
internal val PixelBounds.height get() = bottom - top

/** All coordinates are relative to the active framebuffer, even for a rebased Apple display. */
internal fun subscriptionFor(
    visible: PixelBounds,
    display: PixelBounds,
    previous: PixelBounds,
): PixelBounds {
    // A display switch can briefly leave the UI with the old framebuffer dimensions.
    if (!visible.isCoveredBy(display) || visible == display) return display
    fun padded(divisor: Int): PixelBounds {
        val dx = (visible.width + divisor - 1) / divisor
        val dy = (visible.height + divisor - 1) / divisor
        return PixelBounds(
            maxOf(display.left, (visible.left - dx) and -16),
            maxOf(display.top, (visible.top - dy) and -16),
            minOf(display.right, (visible.right + dx + 15) and -16),
            minOf(display.bottom, (visible.bottom + dy + 15) and -16),
        )
    }
    val next = padded(4)
    // Keep an inner guard for motion, but release excess area after zooming in.
    return if (previous.isCoveredBy(display) && padded(12).isCoveredBy(previous) &&
        previous.width * 4 <= next.width * 5 && previous.height * 4 <= next.height * 5
    ) previous else next
}

/** Shift clipped overscan to the other edge so a pan preserves the bitmap dimensions. */
internal fun cropAxis(start: Int, end: Int, limit: Int, margin: Int, scale: Int): IntRange {
    val extent = ((end - start + 2 * margin + scale - 1) / scale * scale).coerceAtMost(limit)
    val offset = (start - margin).coerceIn(0, limit - extent) / scale * scale
    return offset until minOf(limit, maxOf(offset + extent, (end + scale - 1) / scale * scale))
}

internal fun canRetainCrop(
    current: PixelBounds, visible: PixelBounds, desired: PixelBounds, sameScale: Boolean,
): Boolean = sameScale && visible.isCoveredBy(current) &&
    current.width * 4 <= desired.width * 5 && current.height * 4 <= desired.height * 5
