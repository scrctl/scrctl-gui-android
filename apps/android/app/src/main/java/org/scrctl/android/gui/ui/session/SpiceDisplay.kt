package org.scrctl.android.gui.ui.session

import androidx.compose.ui.unit.IntOffset
import org.scrctl.android.gui.session.DisplayScreen
import org.scrctl.android.gui.session.RemoteSession
import org.scrctl.android.gui.session.WheelStep

/** A stale or ambiguous layout cannot safely identify a crop on the primary surface. */
internal fun List<DisplayScreen>.spiceDisplays(width: Int, height: Int): List<DisplayScreen> {
    if (size < 2 || distinctBy { it.id }.size != size) return emptyList()
    if (any {
            it.x < 0 || it.y < 0 || it.width <= 0 || it.height <= 0 ||
                it.width > width - it.x || it.height > height - it.y
        }
    ) return emptyList()
    return this
}

internal val DisplayScreen.origin: IntOffset get() = IntOffset(x, y)

internal fun DisplayScreen.desktopPointer(localX: Int, localY: Int): IntOffset =
    origin + IntOffset(localX.coerceIn(0, width - 1), localY.coerceIn(0, height - 1))

/** Touch, trackpad and wheel all address the same area as the displayed crop. */
internal class LocalPointerSession(
    private val session: RemoteSession,
    private val display: DisplayScreen,
) : RemoteSession by session {
    override fun sendWheel(x: Int, y: Int, step: WheelStep) {
        val point = display.desktopPointer(x, y)
        session.sendWheel(point.x, point.y, step)
    }

    override fun sendPointer(x: Int, y: Int, buttonMask: Int) {
        val point = display.desktopPointer(x, y)
        session.sendPointer(point.x, point.y, buttonMask)
    }
}
