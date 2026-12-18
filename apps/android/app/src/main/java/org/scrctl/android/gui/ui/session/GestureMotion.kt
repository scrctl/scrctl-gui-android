package org.scrctl.android.gui.ui.session

import kotlin.math.abs
import kotlin.math.max

internal enum class GestureSpeed(val gain: Float) { Slow(0.75f), Normal(1.3f), Fast(2f) }

internal data class GestureSettings(
    val speed: GestureSpeed = GestureSpeed.Normal,
    val accelerate: Boolean = true,
    val pointer: GestureSpeed = GestureSpeed.Normal,
    val pointerAccelerate: Boolean = false,
)

// One accumulator per gesture. Measure finger velocity in dp/s before remote display scaling.
internal class GestureMotion(private val settings: GestureSettings, private var lastTime: Long) {
    private var x = 0f
    private var y = 0f

    fun move(deltaX: Float, deltaY: Float, time: Long, density: Float, wheelStep: Float, send: (Int, Int) -> Unit) {
        val gain = gain(deltaX, deltaY, time, density) / wheelStep
        emit(deltaX, deltaY, gain, send)
    }

    fun gain(deltaX: Float, deltaY: Float, time: Long, density: Float, pointer: Boolean = false): Float {
        val elapsed = time - lastTime
        lastTime = time
        val enabled = if (pointer) settings.pointerAccelerate else settings.accelerate
        val boost = if (enabled && elapsed in 1L..100L) {
            val velocity = max(abs(deltaX), abs(deltaY)) * 1000f / (elapsed * density)
            ((velocity - 350f) / 1250f).coerceIn(0f, 1f)
        } else 0f
        val base = if (!pointer) settings.speed.gain else when (settings.pointer) {
            GestureSpeed.Slow -> 0.65f
            GestureSpeed.Normal -> 1f
            GestureSpeed.Fast -> 1.6f
        }
        return base * (1f + boost)
    }

    private fun emit(deltaX: Float, deltaY: Float, gain: Float, send: (Int, Int) -> Unit) {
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
