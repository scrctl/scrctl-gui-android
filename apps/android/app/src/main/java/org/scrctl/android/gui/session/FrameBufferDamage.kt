package org.scrctl.android.gui.session

/** The pixels by which the back bitmap differs from the latest front bitmap. */
internal data class PixelBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    init { require(left < right && top < bottom) }

    fun union(other: PixelBounds) = PixelBounds(
        minOf(left, other.left), minOf(top, other.top),
        maxOf(right, other.right), maxOf(bottom, other.bottom),
    )

    fun isCoveredBy(other: PixelBounds): Boolean =
        other.left <= left && other.top <= top && other.right >= right && other.bottom >= bottom
}

/** Returns the only region that needs copying before the first successful write. */
internal fun syncRegion(stale: PixelBounds?, fullFrame: Boolean, firstBand: PixelBounds): PixelBounds? =
    if (stale == null || fullFrame || stale.isCoveredBy(firstBand)) null else stale
