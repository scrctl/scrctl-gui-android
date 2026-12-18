package org.scrctl.android.gui.ui.session

import kotlin.math.abs
import kotlin.math.max

internal enum class HpScrollSpeed(val gain: Float) { Slow(0.75f), Normal(1.3f), Fast(2f) }

internal data class HpScrollSettings(
    val speed: HpScrollSpeed = HpScrollSpeed.Normal,
    val accelerate: Boolean = true,
)

// One accumulator per gesture. Measure finger velocity in dp/s before remote display scaling.
internal class HpScroll(private val settings: HpScrollSettings, private var lastTime: Long) {
    private var x = 0f
    private var y = 0f

    fun move(deltaX: Float, deltaY: Float, time: Long, density: Float, wheelStep: Float, send: (Int, Int) -> Unit) {
        val elapsed = time - lastTime
        lastTime = time
        val boost = if (settings.accelerate && elapsed in 1L..100L) {
            val velocity = max(abs(deltaX), abs(deltaY)) * 1000f / (elapsed * density)
            ((velocity - 350f) / 1250f).coerceIn(0f, 1f)
        } else 0f
        val gain = settings.speed.gain * (1f + boost) / wheelStep
        x -= deltaX * gain
        y -= deltaY * gain
        // HP accepts up to 32 ticks per axis per record. Drop excess whole ticks, never replay them.
        val dx = x.toInt()
        val dy = y.toInt()
        x -= dx
        y -= dy
        if (dx != 0 || dy != 0) send(dx.coerceIn(-32, 32), dy.coerceIn(-32, 32))
    }
}
