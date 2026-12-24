package org.scrctl.android.gui.ui.session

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

@Composable
internal fun Modifier.draggableControl(
    bounds: IntSize, anchor: Offset, onDrop: (Offset, Offset, Float) -> Unit,
): Modifier {
    var measured by remember { mutableStateOf(IntSize.Zero) }
    var drag by remember { mutableStateOf(Offset.Zero) }
    val travel = Offset((bounds.width - measured.width).coerceAtLeast(0).toFloat(),
        (bounds.height - measured.height).coerceAtLeast(0).toFloat())
    val origin = Offset(travel.x * anchor.x, travel.y * anchor.y)
    val drop by rememberUpdatedState(onDrop)
    return absoluteOffset {
        IntOffset((origin.x + drag.x).coerceIn(0f, travel.x).roundToInt(),
            (origin.y + drag.y).coerceIn(0f, travel.y).roundToInt())
    }.onSizeChanged { measured = it }.pointerInput(bounds, anchor, measured) {
        try {
            detectDragGestures(
                onDragCancel = { drag = Offset.Zero },
                onDragEnd = {
                    drop(origin + drag, travel, 36.dp.toPx())
                    drag = Offset.Zero
                },
            ) { change, delta ->
                change.consume()
                drag += delta
            }
        } finally { drag = Offset.Zero }
    }
}
