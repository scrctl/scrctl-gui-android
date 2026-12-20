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

/** Return the stale area if it is not fully replaced by this update. */
internal fun syncRegion(stale: PixelBounds?, fullFrame: Boolean, replacement: PixelBounds): PixelBounds? =
    if (stale == null || fullFrame || stale.isCoveredBy(replacement)) null else stale


/** Copy only stale pixels outside the first rectangle, including all its bands.
 * A failed band forces a full baseline before this bitmap can be published.
 */
internal inline fun syncUncovered(stale: PixelBounds?, fullFrame: Boolean, replacement: PixelBounds, copy: (PixelBounds) -> Unit) {
    val old = syncRegion(stale, fullFrame, replacement) ?: return
    val l = maxOf(old.left, replacement.left)
    val r = minOf(old.right, replacement.right)
    val t = maxOf(old.top, replacement.top)
    val b = minOf(old.bottom, replacement.bottom)
    if (l >= r || t >= b) {
        copy(old)
        return
    }
    if (old.top < t) copy(PixelBounds(old.left, old.top, old.right, t))
    if (b < old.bottom) copy(PixelBounds(old.left, b, old.right, old.bottom))
    if (old.left < l) copy(PixelBounds(old.left, t, l, b))
    if (r < old.right) copy(PixelBounds(r, t, old.right, b))
}
