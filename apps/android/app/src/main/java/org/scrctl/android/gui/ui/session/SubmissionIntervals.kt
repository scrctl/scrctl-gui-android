package org.scrctl.android.gui.ui.session

/** Main-thread commit callbacks for consecutive, visibly different remote samples.
 * Intervals above 500 ms can include idle time. This is not display scanout timing.
 */
internal class SubmissionIntervals {
    data class Window(val maxMillis: Double, val longCount: Int)

    private var previousOrdinal = -1L
    private var previousNanos: Long? = null
    private var maxNanos = 0L
    private var longCount = 0

    fun observe(ordinal: Long, commitNanos: Long, changedRemote: Boolean?) {
        // A local redraw or missed sample breaks continuity. An identical remote
        // submission merely extends the time the previous image was visible.
        if (ordinal != previousOrdinal + 1 || changedRemote == null) previousNanos = null
        previousOrdinal = ordinal
        if (changedRemote != true) return
        val before = previousNanos
        previousNanos = commitNanos
        if (before == null) return
        val gap = commitNanos - before
        if (gap !in 1L..500_000_000L) return
        maxNanos = maxOf(maxNanos, gap)
        if (gap > 100_000_000L) longCount++
    }

    /** Keep the last valid sample so an interval spanning two windows is counted once. */
    fun takeWindow(): Window? {
        if (maxNanos == 0L) return null
        val result = Window(maxNanos / 1_000_000.0, longCount)
        maxNanos = 0
        longCount = 0
        return result
    }
}
