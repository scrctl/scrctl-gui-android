package org.scrctl.android.gui.ui.session

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import org.scrctl.android.gui.session.DisplayScreen
import org.scrctl.android.gui.session.SessionEvent
import org.scrctl.android.gui.session.UniFfiRemoteSession

private val FramebufferBackground = Color(0xFF000000)

@Composable
internal fun BoxScope.RemoteSessionCanvas(
    viewport: SessionViewport,
    frame: () -> SessionEvent.Frame?,
    bandSizePx: IntSize,
    remoteWidth: Int,
    remoteHeight: Int,
    localDisplay: DisplayScreen?,
    zoomed: Boolean,
    showRemoteCursor: Boolean,
    centeredTrackpad: Boolean,
    cursorPosition: () -> IntOffset?,
    cursorShape: () -> SessionEvent.Cursor?,
    presentationMeter: FrameSubmissionMeter?,
    vulkan: UniFfiRemoteSession?,
    hp: org.scrctl.android.gui.session.HpRemoteSession? = null,
) {
    // HP needs a surface before the first frame. Keep the same TextureView through
    // authentication, decoding and presentation, including zoom and orientation changes.
    val live = frame()
    if (live == null && hp == null) return
    val hardwareViewport = vulkan?.vulkanSubmission?.collectAsStateWithLifecycle()?.value?.viewport
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var hardwareActive = false
    val renderer = hp ?: vulkan
    if (renderer != null) {
        val desktop = Size(bandSizePx.width * viewport.zoom, bandSizePx.height * viewport.zoom)
        val origin = Offset(canvasSize.width / 2f, canvasSize.height / 2f) +
            viewport.pan * viewport.zoom - Offset(desktop.width / 2, desktop.height / 2)
        val crop = live?.viewport ?: SessionEvent.Viewport(0, 0, 0, 0, 1)
        val scaleX = desktop.width / remoteWidth.coerceAtLeast(1)
        val scaleY = desktop.height / remoteHeight.coerceAtLeast(1)
        val destination = Rect(
            left = origin.x + crop.x * scaleX,
            top = origin.y + crop.y * scaleY,
            right = origin.x + (crop.x + crop.width) * scaleX,
            bottom = origin.y + (crop.y + crop.height) * scaleY,
        )
        val cornerRadius = CornerRadius(with(LocalDensity.current) { 16.dp.toPx() })
        val desktopShape = GenericShape { _, _ ->
            addRoundRect(RoundRect(
                left = origin.x, top = origin.y,
                right = origin.x + desktop.width, bottom = origin.y + desktop.height,
                cornerRadius = cornerRadius,
            ))
        }
        val textureModifier = Modifier.fillMaxSize()
        val ready = SessionTexture(
            renderer, if (live == null) Rect.Zero else destination,
            if (zoomed) textureModifier else textureModifier.clip(desktopShape),
        )
        hardwareActive = ready && (hp != null || hardwareViewport == live?.viewport)
    }
    val canvasModifier = Modifier.fillMaxSize()
    Canvas(modifier = if (renderer == null) canvasModifier else canvasModifier.onSizeChanged { canvasSize = it }) {
        if (live == null) return@Canvas
        val desktop = Size(bandSizePx.width * viewport.zoom, bandSizePx.height * viewport.zoom)
        val origin = center + viewport.pan * viewport.zoom - Offset(desktop.width / 2, desktop.height / 2)
        val crop = live.viewport
        val scaleX = desktop.width / remoteWidth
        val scaleY = desktop.height / remoteHeight
        val local = IntOffset(crop.x, crop.y) - (localDisplay?.origin ?: IntOffset.Zero)
        val left = (origin.x + local.x * scaleX).roundToInt()
        val top = (origin.y + local.y * scaleY).roundToInt()
        val right = (origin.x + (local.x + crop.width) * scaleX).roundToInt()
        val bottom = (origin.y + (local.y + crop.height) * scaleY).roundToInt()
        fun DrawScope.drawDesktop() {
            if (hardwareActive) return
            val bitmap = live.bitmap ?: return
            drawImage(
                image = bitmap.asImageBitmap(),
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(bitmap.width, bitmap.height),
                dstOffset = IntOffset(left, top),
                dstSize = IntSize((right - left).coerceAtLeast(1), (bottom - top).coerceAtLeast(1)),
                filterQuality = if (viewport.zoom > 1.2f) FilterQuality.Medium else FilterQuality.Low,
            )
        }
        if (zoomed) {
            // The bitmap may include overscan margins from a neighboring monitor.
            if (localDisplay == null) drawDesktop()
            else clipRect(origin.x, origin.y, origin.x + desktop.width, origin.y + desktop.height) {
                drawDesktop()
            }
        } else {
            val radius = CornerRadius(16.dp.toPx())
            val outline = Path().apply {
                addRoundRect(
                    RoundRect(
                        left = origin.x, top = origin.y,
                        right = origin.x + desktop.width, bottom = origin.y + desktop.height,
                        cornerRadius = radius,
                    ),
                )
            }
            clipPath(outline) {
                if (!hardwareActive) drawRect(FramebufferBackground, topLeft = origin, size = desktop)
                drawDesktop()
                drawPath(outline, Color.White.copy(alpha = 0.08f), style = Stroke(1.dp.toPx()))
            }
        }
        if (!hardwareActive) presentationMeter?.record(live, left, top, right, bottom, size)
        // Without a separate cursor shape, the framebuffer is authoritative.
        // Some servers already draw their pointer there.
        if (showRemoteCursor) {
            val shape = cursorShape() ?: return@Canvas
            val bitmap = shape.bitmap ?: return@Canvas
            val position = cursorPosition()
            if (localDisplay != null && !centeredTrackpad && position != null &&
                (position.x !in 0 until remoteWidth || position.y !in 0 until remoteHeight)
            ) return@Canvas
            val x = position?.x?.coerceIn(0, remoteWidth - 1)?.toFloat() ?: (remoteWidth * 0.5f)
            val y = position?.y?.coerceIn(0, remoteHeight - 1)?.toFloat() ?: (remoteHeight * 0.55f)
            val pointer = if (centeredTrackpad) {
                Offset(origin.x + viewport.trackpadPosition.x * desktop.width, origin.y + viewport.trackpadPosition.y * desktop.height)
            } else {
                Offset(origin.x + x * scaleX, origin.y + y * scaleY)
            }
            clipRect {
                val scale = 24.dp.toPx() / maxOf(bitmap.width, bitmap.height)
                drawImage(
                    image = bitmap.asImageBitmap(),
                    dstOffset = IntOffset(
                        (pointer.x - shape.hotspotX * scale).roundToInt(),
                        (pointer.y - shape.hotspotY * scale).roundToInt(),
                    ),
                    dstSize = IntSize(
                        (bitmap.width * scale).roundToInt().coerceAtLeast(1),
                        (bitmap.height * scale).roundToInt().coerceAtLeast(1),
                    ),
                    filterQuality = FilterQuality.None,
                )
            }
        }
    }
}
