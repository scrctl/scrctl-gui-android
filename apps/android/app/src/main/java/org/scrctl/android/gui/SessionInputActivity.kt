package org.scrctl.android.gui

import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import org.scrctl.android.gui.session.SunshineAxis
import org.scrctl.android.gui.session.SunshinePadAxes
import org.scrctl.android.gui.session.SunshineRemoteSession
import org.scrctl.android.gui.session.hasSource
import org.scrctl.android.gui.session.isGamepadSource
import org.scrctl.android.gui.session.isPhysicalGamepad

/** Joystick motion is dispatched by the window, outside Compose's touch and mouse gesture stream. */
abstract class SessionInputActivity : ComponentActivity() {
    private var gamepads: GamepadDispatcher? = null

    internal fun bindGamepads(session: SunshineRemoteSession, enabled: Boolean): AutoCloseable {
        gamepads?.close()
        val dispatcher = GamepadDispatcher(this, session, enabled)
        gamepads = dispatcher
        lifecycle.addObserver(dispatcher)
        return AutoCloseable {
            if (gamepads === dispatcher) {
                gamepads = null
                dispatcher.close()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        gamepads?.focus(hasFocus)
    }

    // Intercept controller buttons before Compose focus traversal. AndroidX marks its
    // intermediate ComponentActivity restricted, including this public Activity override.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        gamepads?.key(event) == true || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        gamepads?.motion(event) == true || super.dispatchGenericMotionEvent(event)
}

private class GamepadDispatcher(
    private val activity: SessionInputActivity,
    private val session: SunshineRemoteSession,
    private val enabled: Boolean,
) : LifecycleEventObserver, InputManager.InputDeviceListener {
    private val manager = activity.getSystemService(InputManager::class.java)
    private val pads get() = session.gamepads
    private var listening = false
    private val profiles = mutableMapOf<Int, SunshinePadAxes>()

    private fun active() = enabled && session.acceptsGamepads && activity.hasWindowFocus() &&
        activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
        when (event) {
            Lifecycle.Event.ON_CREATE -> {
                manager?.registerInputDeviceListener(this, Handler(Looper.getMainLooper()))
                listening = manager != null
                scan()
            }
            Lifecycle.Event.ON_RESUME -> focus(activity.hasWindowFocus())
            Lifecycle.Event.ON_PAUSE -> focus(false)
            Lifecycle.Event.ON_DESTROY -> close()
            else -> Unit
        }
    }

    fun focus(focused: Boolean) {
        if (focused) scan() else pads.pause(SystemClock.uptimeMillis())
    }

    fun close() {
        activity.lifecycle.removeObserver(this)
        if (!listening) return
        listening = false
        manager?.unregisterInputDeviceListener(this)
        profiles.clear()
        focus(false)
    }

    override fun onInputDeviceAdded(deviceId: Int) = scan()
    override fun onInputDeviceRemoved(deviceId: Int) = scan()
    override fun onInputDeviceChanged(deviceId: Int) = scan()

    private fun scan() {
        if (!listening || manager == null) return
        profiles.clear()
        val devices = manager.inputDeviceIds.asIterable().mapNotNull { id ->
            val device = manager.getInputDevice(id) ?: return@mapNotNull null
            if (id < 0 || !isGamepadSource(device.sources)) return@mapNotNull null
            val ranges = device.motionRanges.filter { it.source.hasSource(InputDevice.SOURCE_JOYSTICK) }
                .associate { it.axis to SunshineAxis(it.min, it.max, it.flat) }
            val stick = MotionEvent.AXIS_X in ranges && MotionEvent.AXIS_Y in ranges
            val buttons = device.supportsSource(InputDevice.SOURCE_GAMEPAD) && device.hasKeys(
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X,
                KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
            ).any { it }
            if (!isPhysicalGamepad(device.sources, device.isVirtual, stick, buttons)) return@mapNotNull null
            val profile = SunshinePadAxes(ranges)
            profiles[id] = profile
            profile.device(id, device.descriptor)
        }
        pads.sync(devices, SystemClock.uptimeMillis(), active())
    }

    fun key(event: KeyEvent): Boolean {
        if (!listening || !active() || !pads.hasSlot(event.deviceId) ||
            event.action !in KeyEvent.ACTION_DOWN..KeyEvent.ACTION_UP
        ) return false
        return pads.key(event.deviceId, event.source, event.keyCode,
            event.action == KeyEvent.ACTION_DOWN && !event.isCanceled, event.repeatCount > 0, event.downTime)
    }

    fun motion(event: MotionEvent): Boolean {
        if (!listening || !active() || !pads.hasSlot(event.deviceId) ||
            !event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.actionMasked != MotionEvent.ACTION_MOVE
        ) return false
        val profile = profiles[event.deviceId] ?: return false
        return pads.move(event.deviceId, event.eventTime, profile.read(event::getAxisValue))
    }
}
