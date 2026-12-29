package org.scrctl.android.gui.ui.session

import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.isForwardPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import org.scrctl.android.gui.SessionInputActivity
import org.scrctl.android.gui.session.SunshineRemoteSession
import org.scrctl.android.gui.session.WheelStep
import org.scrctl.android.gui.session.isSunshineKeyboard
import org.scrctl.android.gui.ui.theme.findActivity

/** Capture physical keys only while the video canvas owns focus. IME commits use the text path. */
@Composable
internal fun Modifier.sunshineHardware(
    session: SunshineRemoteSession?,
    inputGeneration: Long,
    enabled: Boolean,
    keyboard: Boolean,
    screen: IntSize,
    band: IntSize,
    width: Int,
    height: Int,
    viewport: SessionViewport,
    trackPointer: (Int, Int) -> Unit,
): Modifier {
    if (session == null) return this
    val active = enabled && width > 0 && height > 0 && band.width > 0 && band.height > 0
    val activity = LocalContext.current.findActivity() as? SessionInputActivity
    DisposableEffect(session, activity, inputGeneration, active) {
        val binding = activity?.bindGamepads(session, active)
        onDispose { binding?.close() }
    }
    if (!active) return this
    val focus = remember(session) { FocusRequester() }
    LaunchedEffect(session, keyboard) {
        if (keyboard) focus.requestFocus()
    }
    val keyboardModifier = if (!keyboard) Modifier else Modifier
        .onPreviewKeyEvent { key ->
            val native = key.nativeKeyEvent
            val device = native.device ?: return@onPreviewKeyEvent false
            if (native.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD ||
                !isSunshineKeyboard(native.source, device.sources, device.keyboardType) ||
                native.action !in KeyEvent.ACTION_DOWN..KeyEvent.ACTION_UP
            ) return@onPreviewKeyEvent false
            val symbol = sunshineHardwareKeysym(native.keyCode) ?: return@onPreviewKeyEvent false
            if (native.repeatCount == 0) session.sendKey(symbol, native.action == KeyEvent.ACTION_DOWN)
            true
        }
        .focusRequester(focus)
        .onFocusChanged { if (!it.isFocused) session.releaseHeldInput() }
        .focusable()
    return then(keyboardModifier).pointerInput(session, screen, band, width, height) {
        val buttons = SunshineMouseButtons()
        var wheel = Offset.Zero
        var pressed = 0
        try {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val mouse = event.changes.firstOrNull { it.type == PointerType.Mouse } ?: continue
                    val mask = with(event.buttons) {
                        (if (isPrimaryPressed) 1 else 0) or (if (isTertiaryPressed) 2 else 0) or
                            (if (isSecondaryPressed) 4 else 0) or (if (isBackPressed) 8 else 0) or
                            (if (isForwardPressed) 16 else 0)
                    }
                    val position = mouse.position
                    val zoom = viewport.zoom
                    val pan = viewport.pan
                    val inside = event.type != PointerEventType.Exit &&
                        abs(position.x - screen.width / 2f - pan.x * zoom) < band.width * zoom / 2f &&
                        abs(position.y - screen.height / 2f - pan.y * zoom) < band.height * zoom / 2f
                    val next = buttons.update(mask, inside, event.type == PointerEventType.Press)
                    if (inside) {
                        val (x, y) = remotePoint(position, screen, band, width, height, zoom, pan)
                        session.sendPointer(x, y, next)
                        trackPointer(x, y)
                        if (event.type == PointerEventType.Scroll) {
                            wheel += mouse.scrollDelta
                            val dx = wheel.x.toInt()
                            val dy = wheel.y.toInt()
                            wheel -= Offset(dx.toFloat(), dy.toFloat())
                            repeat(abs(dy.coerceIn(-12, 12))) {
                                session.sendWheel(x, y, if (dy > 0) WheelStep.Down else WheelStep.Up)
                            }
                            repeat(abs(dx.coerceIn(-12, 12))) {
                                session.sendWheel(x, y, if (dx > 0) WheelStep.Right else WheelStep.Left)
                            }
                        }
                    } else if (next != pressed) {
                        session.sendPointer(-1, -1, next)
                    }
                    pressed = next
                    mouse.consume()
                }
            }
        } finally {
            if (pressed != 0) session.sendPointer(-1, -1, 0)
        }
    }
}

/** A press that started on a black bar must not become a click when it crosses into the video. */
internal class SunshineMouseButtons {
    private var last = 0
    private var held = 0

    fun update(mask: Int, inside: Boolean, press: Boolean): Int {
        held = held and mask
        if (inside && press) held = held or (mask and last.inv())
        last = mask
        return held
    }
}

/** Use unmodified symbols on both edges. Shift and its siblings travel as separate events. */
internal fun sunshineHardwareKeysym(code: Int): Int? = when (code) {
    in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 'a'.code + code - KeyEvent.KEYCODE_A
    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> '0'.code + code - KeyEvent.KEYCODE_0
    in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> 0xffbe + code - KeyEvent.KEYCODE_F1
    in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> 0xffb0 + code - KeyEvent.KEYCODE_NUMPAD_0
    KeyEvent.KEYCODE_SPACE -> ' '.code
    KeyEvent.KEYCODE_GRAVE -> '`'.code
    KeyEvent.KEYCODE_MINUS -> '-'.code
    KeyEvent.KEYCODE_EQUALS -> '='.code
    KeyEvent.KEYCODE_LEFT_BRACKET -> '['.code
    KeyEvent.KEYCODE_RIGHT_BRACKET -> ']'.code
    KeyEvent.KEYCODE_BACKSLASH -> '\\'.code
    KeyEvent.KEYCODE_SEMICOLON -> ';'.code
    KeyEvent.KEYCODE_APOSTROPHE -> '\''.code
    KeyEvent.KEYCODE_COMMA -> ','.code
    KeyEvent.KEYCODE_PERIOD -> '.'.code
    KeyEvent.KEYCODE_SLASH -> '/'.code
    KeyEvent.KEYCODE_ENTER -> 0xff0d
    KeyEvent.KEYCODE_TAB -> 0xff09
    KeyEvent.KEYCODE_DEL -> 0xff08
    KeyEvent.KEYCODE_FORWARD_DEL -> 0xffff
    KeyEvent.KEYCODE_ESCAPE -> 0xff1b
    KeyEvent.KEYCODE_DPAD_LEFT -> 0xff51
    KeyEvent.KEYCODE_DPAD_UP -> 0xff52
    KeyEvent.KEYCODE_DPAD_RIGHT -> 0xff53
    KeyEvent.KEYCODE_DPAD_DOWN -> 0xff54
    KeyEvent.KEYCODE_MOVE_HOME -> 0xff50
    KeyEvent.KEYCODE_MOVE_END -> 0xff57
    KeyEvent.KEYCODE_PAGE_UP -> 0xff55
    KeyEvent.KEYCODE_PAGE_DOWN -> 0xff56
    KeyEvent.KEYCODE_INSERT -> 0xff63
    KeyEvent.KEYCODE_SHIFT_LEFT -> 0xffe1
    KeyEvent.KEYCODE_SHIFT_RIGHT -> 0xffe2
    KeyEvent.KEYCODE_CTRL_LEFT -> 0xffe3
    KeyEvent.KEYCODE_CTRL_RIGHT -> 0xffe4
    KeyEvent.KEYCODE_CAPS_LOCK -> 0xffe5
    KeyEvent.KEYCODE_ALT_LEFT -> 0xffe9
    KeyEvent.KEYCODE_ALT_RIGHT -> 0xffea
    KeyEvent.KEYCODE_META_LEFT -> 0xffeb
    KeyEvent.KEYCODE_META_RIGHT -> 0xffec
    KeyEvent.KEYCODE_NUM_LOCK -> 0xff7f
    KeyEvent.KEYCODE_NUMPAD_ENTER -> 0xff8d
    KeyEvent.KEYCODE_NUMPAD_MULTIPLY -> 0xffaa
    KeyEvent.KEYCODE_NUMPAD_ADD -> 0xffab
    KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> 0xffad
    KeyEvent.KEYCODE_NUMPAD_DOT -> 0xffae
    KeyEvent.KEYCODE_NUMPAD_DIVIDE -> 0xffaf
    else -> null
}
