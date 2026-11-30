package org.scrctl.android.gui.ui.session

import android.graphics.Bitmap
import android.os.Build
import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.ceil
import kotlin.math.floor
import org.scrctl.android.gui.session.RemoteSession
import org.scrctl.android.gui.session.SessionEvent

@Composable
internal fun rememberFrameSubmissionMeter(view: View, session: RemoteSession): FrameSubmissionMeter? {
    if (Build.VERSION.SDK_INT < 29 || !view.isHardwareAccelerated) return null
    val meter = remember(view, session) { FrameSubmissionMeter(view) }
    DisposableEffect(meter) {
        view.viewTreeObserver.addOnPreDrawListener(meter)
        onDispose {
            view.viewTreeObserver.removeOnPreDrawListener(meter)
            meter.close()
        }
    }
    return meter
}

/** Observes submission of the app window buffer on the main thread. */
@RequiresApi(29)
internal class FrameSubmissionMeter(private val view: View) : ViewTreeObserver.OnPreDrawListener {
    data class Snapshot(val distinct: Long, val replaced: Long)

    private class DrawPass(var sample: Sample? = null)
    private data class Sample(val sequence: Long, val fingerprint: Fingerprint?)
    private data class Fingerprint(val width: Int, val height: Int, val digest: ByteArray)

    private var pass: DrawPass? = null
    private var closed = false
    private var lastSequence: Long? = null
    private var lastFingerprint: Fingerprint? = null
    private var distinct = 0L
    private var replaced = 0L
    private val hash = MessageDigest.getInstance("SHA-256")
    private val bytes = ByteBuffer.allocate(128 * 1024)
    private val integers = bytes.asIntBuffer()
    private val pixels = IntArray(integers.capacity())

    override fun onPreDraw(): Boolean {
        // Register before ViewRoot starts drawing; the canvas fills in the sample
        // only if the remote image is actually drawn in this traversal.
        val current = DrawPass()
        pass = current
        view.viewTreeObserver.registerFrameCommitCallback {
            if (pass === current) pass = null
            if (!closed) current.sample?.let(::committed)
        }
        return true
    }

    fun close() {
        closed = true
        pass = null
    }

    fun snapshot(): Snapshot? =
        if (lastSequence != null) Snapshot(distinct, replaced) else null

    fun record(frame: SessionEvent.Frame, left: Int, top: Int, right: Int, bottom: Int, canvas: Size) {
        val current = pass ?: return
        if (frame.sequence <= (lastSequence ?: 0L) || current.sample?.sequence == frame.sequence) return
        val bitmap = frame.bitmap ?: return
        val x0 = floor((-left.toFloat() / (right - left).coerceAtLeast(1)) * bitmap.width).toInt()
            .coerceIn(0, bitmap.width)
        val x1 = ceil(((canvas.width - left) / (right - left).coerceAtLeast(1)) * bitmap.width).toInt()
            .coerceIn(0, bitmap.width)
        val y0 = floor((-top.toFloat() / (bottom - top).coerceAtLeast(1)) * bitmap.height).toInt()
            .coerceIn(0, bitmap.height)
        val y1 = ceil(((canvas.height - top) / (bottom - top).coerceAtLeast(1)) * bitmap.height).toInt()
            .coerceIn(0, bitmap.height)
        if (x0 >= x1 || y0 >= y1) return
        current.sample = Sample(frame.sequence, fingerprint(bitmap, x0, y0, x1 - x0, y1 - y0))
    }

    private fun fingerprint(bitmap: Bitmap, x: Int, y: Int, width: Int, height: Int): Fingerprint? {
        val generation = bitmap.generationId
        val rowsPerRead = maxOf(1, pixels.size / width)
        if (width > pixels.size) return null
        hash.reset()
        for (row in 0 until height step rowsPerRead) {
            val rows = minOf(rowsPerRead, height - row)
            bitmap.getPixels(pixels, 0, width, x, y + row, width, rows)
            integers.clear()
            integers.put(pixels, 0, rows * width)
            hash.update(bytes.array(), 0, rows * width * Int.SIZE_BYTES)
        }
        // The poller reuses bitmaps. Drop an unstable fingerprint while still
        // crediting this update with a submitted window buffer.
        return if (bitmap.generationId == generation) Fingerprint(width, height, hash.digest()) else null
    }

    private fun committed(sample: Sample) {
        val before = lastSequence
        if (before != null) {
            if (sample.sequence <= before) return
            replaced += sample.sequence - before - 1
        }
        lastSequence = sample.sequence

        val next = sample.fingerprint ?: return
        val previous = lastFingerprint
        if (previous == null || previous.width != next.width || previous.height != next.height ||
            !previous.digest.contentEquals(next.digest)
        ) {
            distinct++
        }
        lastFingerprint = next
    }
}
