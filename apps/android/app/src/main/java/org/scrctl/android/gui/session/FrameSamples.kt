package org.scrctl.android.gui.session

// Stable scan lines include both edges. Moving the sample grid on every frame
// would make static content look animated.
internal fun diagnosticRow(index: Int, rows: Int, height: Int): Int =
    if (rows == 1) height / 2 else index * (height - 1) / (rows - 1)

/** Single worker, two bounded buffers. Missed reads never replace a valid baseline. */
internal class FrameSamples {
    private var previous = IntArray(0)
    private var scratch = IntArray(0)
    private var lastWidth = 0
    private var lastHeight = 0

    fun observe(width: Int, height: Int, read: (IntArray, Int) -> Boolean): Boolean? {
        if (width !in 1..65535 || height !in 1..65535) return null
        val rows = minOf(32, height, 65536 / width)
        val count = width * rows
        if (scratch.size != count) scratch = IntArray(count)
        if (!read(scratch, rows)) return null
        val changed = width != lastWidth || height != lastHeight ||
            !previous.contentEquals(scratch)
        lastWidth = width
        lastHeight = height
        val old = previous
        previous = scratch
        scratch = old
        return changed
    }
}
