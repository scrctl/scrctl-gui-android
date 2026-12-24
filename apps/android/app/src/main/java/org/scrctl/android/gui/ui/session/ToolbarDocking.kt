package org.scrctl.android.gui.ui.session

import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.scrctl.android.gui.data.ToolbarDock
import kotlin.math.roundToInt

internal fun nearestDock(point: Offset, bounds: Offset): ToolbarDock =
    ToolbarDock.entries.minBy {
        when (it) {
            ToolbarDock.Left -> point.x
            ToolbarDock.Right -> bounds.x - point.x
            ToolbarDock.Top -> point.y
            ToolbarDock.Bottom -> bounds.y - point.y
        }
    }

internal fun restoreAnchor(point: Offset, travel: Offset, threshold: Float): Offset {
    fun snap(v: Float, length: Float) = when {
        length <= 0 -> 1f
        minOf(v, length - v) <= threshold -> if (v < length / 2) 0f else 1f
        else -> v / length
    }
    return when (nearestDock(point, travel)) {
        ToolbarDock.Left -> Offset(0f, snap(point.y, travel.y))
        ToolbarDock.Right -> Offset(1f, snap(point.y, travel.y))
        ToolbarDock.Top -> Offset(snap(point.x, travel.x), 0f)
        ToolbarDock.Bottom -> Offset(snap(point.x, travel.x), 1f)
    }
}

internal fun ToolbarDock.preview(point: Offset, bounds: Offset, radius: Float, margin: Float): ToolbarDock {
    val horizontal = minOf(point.y, bounds.y - point.y)
    val vertical = minOf(point.x, bounds.x - point.x)
    if (minOf(horizontal, vertical) > radius) return this
    val candidate = nearestDock(point, bounds)
    if (candidate.vertical != this.vertical && kotlin.math.abs(horizontal - vertical) < margin) return this
    return candidate
}

internal val ToolbarDock.vertical get() = this == ToolbarDock.Left || this == ToolbarDock.Right

@Composable
internal fun Modifier.draggableControl(
    bounds: IntSize, anchor: Offset,
    onPreview: ((Offset?) -> Unit)? = null,
    onDrop: (Offset, Offset, Float) -> Unit,
): Modifier {
    var measured by remember { mutableStateOf(IntSize.Zero) }
    var finger by remember { mutableStateOf<Offset?>(null) }
    val travel = Offset((bounds.width - measured.width).coerceAtLeast(0).toFloat(),
        (bounds.height - measured.height).coerceAtLeast(0).toFloat())
    val half = Offset(measured.width / 2f, measured.height / 2f)
    val origin = Offset(travel.x * anchor.x, travel.y * anchor.y)
    val target = finger?.let { it - half } ?: origin
    val animated by animateOffsetAsState(target,
        animationSpec = if (finger == null) tween(220) else snap(), label = "Dock control")
    val currentOrigin by rememberUpdatedState(origin)
    val currentTravel by rememberUpdatedState(travel)
    val currentHalf by rememberUpdatedState(half)
    val preview by rememberUpdatedState(onPreview)
    val drop by rememberUpdatedState(onDrop)
    return absoluteOffset {
        val offset = if (finger == null) animated else target
        IntOffset(offset.x.coerceIn(0f, travel.x).roundToInt(), offset.y.coerceIn(0f, travel.y).roundToInt())
    }.onSizeChanged { measured = it }.pointerInput(bounds) {
        fun reset() {
            finger = null
            preview?.invoke(null)
        }
        try {
            detectDragGestures(
                onDragStart = { finger = currentOrigin + it },
                onDragCancel = { reset() },
                onDragEnd = {
                    finger?.let { drop(it - currentHalf, currentTravel, 36.dp.toPx()) }
                    reset()
                },
            ) { change, delta ->
                change.consume()
                val point = (finger ?: currentOrigin + currentHalf) + delta
                finger = point
                preview?.invoke(point)
            }
        } finally { reset() }
    }
}
