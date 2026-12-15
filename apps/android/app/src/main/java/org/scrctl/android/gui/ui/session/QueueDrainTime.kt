package org.scrctl.android.gui.ui.session

import kotlin.math.ceil

/** Time to read the current TCP backlog at the measured rate, assuming no new arrivals. */
internal fun queueDrainMillis(pendingBytes: Long?, bytesPerSecond: Double?): Long? {
    if (pendingBytes == null || pendingBytes < 0) return null
    if (pendingBytes == 0L) return 0L
    if (bytesPerSecond == null || !bytesPerSecond.isFinite() || bytesPerSecond <= 0) return null
    // Reserve zero for an empty queue, even when the estimate is below one millisecond.
    return ceil(pendingBytes * 1000.0 / bytesPerSecond).toLong()
}
