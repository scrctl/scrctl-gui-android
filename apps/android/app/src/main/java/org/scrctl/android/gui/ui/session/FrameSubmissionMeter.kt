package org.scrctl.android.gui.ui.session

import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.scrctl.android.gui.session.FrameSamples
import org.scrctl.android.gui.session.RemoteSession
import org.scrctl.android.gui.session.SessionEvent
import org.scrctl.android.gui.session.UniFfiRemoteSession

@Composable
internal fun rememberFrameSubmissionMeter(view: View, session: RemoteSession): FrameSubmissionMeter? {
    if (Build.VERSION.SDK_INT < 29 || !view.isHardwareAccelerated) return null
    val softwareSession = session as? UniFfiRemoteSession ?: return null
    val meter = remember(view, softwareSession) { FrameSubmissionMeter(view, softwareSession) }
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
internal class FrameSubmissionMeter(
    private val view: View,
    private val session: UniFfiRemoteSession,
) : ViewTreeObserver.OnPreDrawListener {
    data class Snapshot(
        val distinct: Long,
        val replaced: Long,
        val measured: Long,
        val unmeasured: Long,
        val intervals: SubmissionIntervals.Window?,
    )

    private class DrawPass(var sample: Sample? = null)
    private data class Sample(
        val frame: SessionEvent.Frame, val x: Int, val y: Int, val width: Int, val height: Int,
    )

    private var pass: DrawPass? = null
    private var closed = false
    private var lastSequence: Long? = null
    private var measured = 0L
    private var unmeasured = 0L
    private var sampling = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var distinct = 0L
    private var replaced = 0L
    private val samples = FrameSamples()
    private val intervals = SubmissionIntervals()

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
        scope.cancel()
    }

    fun takeSnapshot(): Snapshot? = if (lastSequence != null) {
        Snapshot(distinct, replaced, measured, unmeasured, intervals.takeWindow())
    } else null

    fun record(frame: SessionEvent.Frame, left: Int, top: Int, right: Int, bottom: Int, canvas: Size) {
        val current = pass ?: return
        if (frame.sequence <= (lastSequence ?: 0L) || current.sample?.frame?.sequence == frame.sequence) return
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
        current.sample = Sample(frame, x0, y0, x1 - x0, y1 - y0)
    }

    private fun committed(sample: Sample) {
        val sequence = sample.frame.sequence
        val before = lastSequence
        if (before != null) {
            if (sequence <= before) return
            replaced += sequence - before - 1
        }
        lastSequence = sequence
        // Keep one work item, with no queue retaining old framebuffer objects.
        if (sampling) {
            unmeasured++
            return
        }
        // Timestamp the commit callback, before the asynchronous pixel comparison.
        val commitNanos = SystemClock.elapsedRealtimeNanos()
        val ordinal = measured + unmeasured
        sampling = true
        scope.launch {
            try {
                val changed = withContext(Dispatchers.Default) {
                    samples.observe(sample.width, sample.height) { pixels, rows ->
                        session.tryReadDiagnosticPixels(
                            sample.frame, pixels, sample.x, sample.y, sample.width, sample.height, rows,
                        )
                    }
                }
                intervals.observe(ordinal, commitNanos, if (sample.frame.fromRemote) changed else null)
                if (changed == null) {
                    unmeasured++
                } else {
                    measured++
                    if (changed) distinct++
                }
            } finally {
                sampling = false
            }
        }
    }
}
