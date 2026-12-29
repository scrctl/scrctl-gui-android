package org.scrctl.android.gui.session

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.roundToInt
import uniffi.rfb_ffi.GsGamepad

internal fun Int.hasSource(source: Int) = this and source == source

internal fun isGamepadSource(sources: Int) =
    sources.hasSource(InputDevice.SOURCE_GAMEPAD) || sources.hasSource(InputDevice.SOURCE_JOYSTICK)

internal fun isPhysicalGamepad(sources: Int, virtual: Boolean, stick: Boolean, buttons: Boolean) =
    !virtual && (sources.hasSource(InputDevice.SOURCE_JOYSTICK) && stick ||
        sources.hasSource(InputDevice.SOURCE_GAMEPAD) && buttons)

/** A D-pad alone can be a TV remote. A gamepad can also advertise itself as a keyboard. */
internal fun isSunshineKeyboard(source: Int, sources: Int, keyboardType: Int) =
    source.hasSource(InputDevice.SOURCE_KEYBOARD) && !isGamepadSource(sources) &&
        keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC

internal data class SunshineAxis(val min: Float, val max: Float, val flat: Float) {
    private val center = if (min < 0f && max > 0f) 0f else (min + max) * .5f

    private fun scale(distance: Float, span: Float, limit: Int): Int {
        if (!distance.isFinite() || !span.isFinite() || !flat.isFinite() || span <= 0f) return 0
        val dead = flat.coerceAtLeast(0f)
        if (distance <= dead || span <= dead) return 0
        return (((distance - dead) / (span - dead)).coerceAtMost(1f) * limit).roundToInt()
    }

    fun stick(value: Float): Int = if (value < center) -scale(center - value, center - min, 32767)
        else scale(value - center, max - center, 32767)

    fun trigger(value: Float) = scale(value - min, max - min, 255)
}

internal data class SunshinePadMotion(
    val leftX: Int = 0, val leftY: Int = 0, val rightX: Int = 0, val rightY: Int = 0,
    val leftTrigger: Int = 0, val rightTrigger: Int = 0, val hat: Int = 0,
) {
    val active: Int get() = (if (leftX != 0 || leftY != 0) 1 else 0) or
        (if (rightX != 0 || rightY != 0) 2 else 0) or (if (leftTrigger != 0) 4 else 0) or
        (if (rightTrigger != 0) 8 else 0) or (if (hat != 0) 16 else 0)

    fun excluding(mask: Int) = if (mask == 0) this else SunshinePadMotion(
        if (mask and 1 != 0) 0 else leftX, if (mask and 1 != 0) 0 else leftY,
        if (mask and 2 != 0) 0 else rightX, if (mask and 2 != 0) 0 else rightY,
        if (mask and 4 != 0) 0 else leftTrigger, if (mask and 8 != 0) 0 else rightTrigger,
        if (mask and 16 != 0) 0 else hat,
    )
}

/** Read only joystick ranges. Combined controller/touchpad devices reuse the same X/Y axis IDs. */
internal class SunshinePadAxes(private val ranges: Map<Int, SunshineAxis>) {
    private val standardRight = MotionEvent.AXIS_Z in ranges && MotionEvent.AXIS_RZ in ranges
    private val leftTrigger = triggerAxis(MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE)
    private val rightTrigger = triggerAxis(MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS)

    private fun triggerAxis(primary: Int, alias: Int) = listOf(primary, alias).firstOrNull {
        ranges[it]?.run { max > min && flat < max - min } == true
    }

    fun device(id: Int, descriptor: String) =
        SunshinePadDevice(id, descriptor, leftTrigger != null, rightTrigger != null)

    fun read(value: (Int) -> Float): SunshinePadMotion {
        fun stick(axis: Int) = ranges[axis]?.stick(value(axis)) ?: 0
        fun trigger(axis: Int?) = axis?.let { ranges.getValue(it).trigger(value(it)) } ?: 0
        val x = stick(MotionEvent.AXIS_HAT_X)
        val y = stick(MotionEvent.AXIS_HAT_Y)
        val hat = (if (y < -16383) 1 else if (y > 16383) 2 else 0) or
            (if (x < -16383) 4 else if (x > 16383) 8 else 0)
        return SunshinePadMotion(
            stick(MotionEvent.AXIS_X), -stick(MotionEvent.AXIS_Y),
            stick(if (standardRight) MotionEvent.AXIS_Z else MotionEvent.AXIS_RX),
            -stick(if (standardRight) MotionEvent.AXIS_RZ else MotionEvent.AXIS_RY),
            trigger(leftTrigger), trigger(rightTrigger),
            hat,
        )
    }
}

private val gamepadButtons = mapOf(
    KeyEvent.KEYCODE_DPAD_UP to 1, KeyEvent.KEYCODE_DPAD_DOWN to 2,
    KeyEvent.KEYCODE_DPAD_LEFT to 4, KeyEvent.KEYCODE_DPAD_RIGHT to 8,
    KeyEvent.KEYCODE_DPAD_UP_LEFT to 5, KeyEvent.KEYCODE_DPAD_UP_RIGHT to 9,
    KeyEvent.KEYCODE_DPAD_DOWN_LEFT to 6, KeyEvent.KEYCODE_DPAD_DOWN_RIGHT to 10,
    KeyEvent.KEYCODE_BUTTON_START to 0x10, KeyEvent.KEYCODE_BUTTON_SELECT to 0x20,
    KeyEvent.KEYCODE_BUTTON_THUMBL to 0x40, KeyEvent.KEYCODE_BUTTON_THUMBR to 0x80,
    KeyEvent.KEYCODE_BUTTON_L1 to 0x100, KeyEvent.KEYCODE_BUTTON_R1 to 0x200,
    KeyEvent.KEYCODE_BUTTON_MODE to 0x400,
    KeyEvent.KEYCODE_BUTTON_A to 0x1000, KeyEvent.KEYCODE_BUTTON_B to 0x2000,
    KeyEvent.KEYCODE_BUTTON_X to 0x4000, KeyEvent.KEYCODE_BUTTON_Y to 0x8000,
    KeyEvent.KEYCODE_BUTTON_L2 to 0, KeyEvent.KEYCODE_BUTTON_R2 to 0,
)

internal data class SunshinePadDevice(
    val id: Int, val descriptor: String,
    val analogLeft: Boolean = false, val analogRight: Boolean = false,
)

/** Main-thread state. A controller keeps its slot when another is removed. */
internal class SunshineGamepads(private val send: (GsGamepad) -> Unit) {
    private class Pad(val device: SunshinePadDevice, val index: UByte, var since: Long, var wait: Int) {
        val keys = mutableSetOf<Int>()
        var motion = SunshinePadMotion()
        var last = neutral(index, true)

        fun clear(now: Long) {
            keys.clear()
            wait = wait or motion.active
            motion = SunshinePadMotion()
            since = now
        }

        fun state(): GsGamepad {
            val mask = keys.fold(motion.hat) { bits, code -> bits or gamepadButtons.getValue(code) }
            fun pressure(analog: Int, key: Int) = (if (analog == 0 && key in keys) 255 else analog).toUByte()
            return GsGamepad(
                index, true, mask.toUInt(),
                pressure(motion.leftTrigger, KeyEvent.KEYCODE_BUTTON_L2),
                pressure(motion.rightTrigger, KeyEvent.KEYCODE_BUTTON_R2),
                motion.leftX.toShort(), motion.leftY.toShort(), motion.rightX.toShort(), motion.rightY.toShort(),
            )
        }
    }

    private val pads = mutableMapOf<Int, Pad>()
    private val detached = mutableMapOf<SunshinePadDevice, Pair<UByte, Int>>()
    private var suspended = false

    fun sync(devices: List<SunshinePadDevice>, now: Long, active: Boolean = true) {
        for (pad in pads.values.toList()) if (pad.device !in devices) {
            pads.remove(pad.device.id)
            send(neutral(pad.index, false))
        }
        detached.keys.retainAll(devices.toSet())
        // Keep watching for physical removals while paused, but attach new pads only on resume.
        if (!active) return pause(now)
        if (suspended) {
            suspended = false
            pads.values.forEach { it.since = now }
        }
        val free = (0..3).map { it.toUByte() }.toMutableSet()
        free.removeAll(pads.values.map { it.index }.toSet())
        for (device in devices.sortedBy { detached[it] == null }) {
            if (free.isEmpty()) break
            if (device.id in pads) continue
            val previous = detached.remove(device)
            val index = previous?.first?.takeIf { it in free } ?: free.first()
            free.remove(index)
            val pad = Pad(device, index, now, previous?.second ?: 0)
            pads[device.id] = pad
            send(pad.last)
        }
    }

    fun hasSlot(deviceId: Int) = deviceId in pads

    /** Ordinary keyboard focus changes release held state but keep controllers attached. */
    fun neutralize(now: Long) {
        for (pad in pads.values) {
            pad.clear(now)
            publish(pad)
        }
    }

    /** A popup or a temporary video interruption does not unplug a controller from the game. */
    fun pause(now: Long) {
        if (suspended) return
        suspended = true
        neutralize(now)
    }

    /** Entering observation mode or ending the session removes the remote controllers. */
    fun disconnect() {
        for (pad in pads.values) {
            detached[pad.device] = pad.index to (pad.wait or pad.motion.active)
            send(neutral(pad.index, false))
        }
        pads.clear()
    }

    fun key(id: Int, source: Int, code: Int, pressed: Boolean, repeated: Boolean, downTime: Long): Boolean {
        if (suspended) return false
        val pad = pads[id] ?: return false
        val button = gamepadButtons[code] ?: return false
        if (!isGamepadSource(source) && !(button in 1..15 && source.hasSource(InputDevice.SOURCE_DPAD))) return false
        // Binary trigger events can arrive on either side of an analog sample. Trust the axis
        // throughout its full range, including zero, to avoid a full-press pulse on release.
        if ((code == KeyEvent.KEYCODE_BUTTON_L2 && pad.device.analogLeft) ||
            (code == KeyEvent.KEYCODE_BUTTON_R2 && pad.device.analogRight)) return true
        if (pressed && (repeated || downTime < pad.since)) return true
        val changed = if (pressed) pad.keys.add(code) else pad.keys.remove(code)
        if (changed) publish(pad)
        return true
    }

    fun move(id: Int, time: Long, motion: SunshinePadMotion): Boolean {
        if (suspended) return false
        val pad = pads[id] ?: return false
        if (time < pad.since) return true
        // Resume each stick/trigger independently. Keyboard and buttons never need to wait.
        pad.wait = pad.wait and motion.active
        pad.motion = motion.excluding(pad.wait)
        publish(pad)
        return true
    }

    private fun publish(pad: Pad) {
        val state = pad.state()
        if (state != pad.last) {
            pad.last = state
            send(state)
        }
    }

    private companion object {
        fun neutral(index: UByte, connected: Boolean) = GsGamepad(index, connected, 0u, 0u, 0u, 0, 0, 0, 0)
    }
}
