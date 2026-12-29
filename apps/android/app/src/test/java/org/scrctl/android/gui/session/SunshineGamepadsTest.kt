package org.scrctl.android.gui.session

import android.view.InputDevice as Device
import android.view.KeyEvent as Key
import android.view.MotionEvent as Axis
import org.junit.Assert.*
import org.junit.Test
import uniffi.rfb_ffi.GsGamepad

class SunshineGamepadsTest {
    private val packets = mutableListOf<GsGamepad>()
    private val pads = SunshineGamepads { packets.add(it) }
    private val devices = (10..14).map { SunshinePadDevice(it, "device-$it") }
    private val stick = SunshineAxis(-1f, 1f, .1f)
    private val trigger = SunshineAxis(0f, 1f, 0f)

    private fun connect() {
        pads.sync(devices.take(1), 100)
        packets.clear()
    }

    private fun key(code: Int, pressed: Boolean = true, source: Int = Device.SOURCE_GAMEPAD, time: Long = 101) =
        pads.key(10, source, code, pressed, false, time)

    @Test fun inputSourcesKeepRemotesKeyboardsAndSystemKeysLocal() {
        assertFalse(isPhysicalGamepad(Device.SOURCE_DPAD, false, true, true))
        assertFalse(isPhysicalGamepad(Device.SOURCE_GAMEPAD, true, true, true))
        assertFalse(isPhysicalGamepad(Device.SOURCE_GAMEPAD, false, false, false))
        assertTrue(isPhysicalGamepad(Device.SOURCE_JOYSTICK, false, true, false))
        assertTrue(isPhysicalGamepad(Device.SOURCE_GAMEPAD, false, false, true))
        assertFalse(isSunshineKeyboard(Device.SOURCE_DPAD, Device.SOURCE_DPAD, Device.KEYBOARD_TYPE_NON_ALPHABETIC))
        assertFalse(isSunshineKeyboard(Device.SOURCE_KEYBOARD, Device.SOURCE_GAMEPAD or Device.SOURCE_KEYBOARD,
            Device.KEYBOARD_TYPE_ALPHABETIC))
        assertTrue(isSunshineKeyboard(Device.SOURCE_KEYBOARD, Device.SOURCE_KEYBOARD, Device.KEYBOARD_TYPE_ALPHABETIC))
        connect()
        for (code in listOf(Key.KEYCODE_BACK, Key.KEYCODE_HOME, Key.KEYCODE_VOLUME_UP, Key.KEYCODE_MENU,
            Key.KEYCODE_DPAD_CENTER, Key.KEYCODE_APP_SWITCH, Key.KEYCODE_POWER)) assertFalse(key(code))
        assertFalse(key(Key.KEYCODE_BUTTON_A, source = Device.SOURCE_DPAD))
        assertFalse(key(Key.KEYCODE_DPAD_LEFT, source = Device.SOURCE_KEYBOARD))
        assertTrue(packets.isEmpty())
    }

    @Test fun slotsSurviveReorderAndIgnoreAControllerBeyondFour() {
        pads.sync(devices, 100)
        assertEquals(listOf(0, 1, 2, 3), packets.map { it.index.toInt() })
        assertTrue(packets.all { it.connected && it.buttons == 0u })
        assertFalse(pads.hasSlot(14))
        assertFalse(pads.key(14, Device.SOURCE_GAMEPAD, Key.KEYCODE_BUTTON_B, true, false, 110))
        assertFalse(pads.move(14, 110, SunshinePadMotion(leftX = 33)))
        pads.sync(devices.reversed(), 110)
        assertEquals(4, packets.size)
        pads.sync(devices.filterNot { it.id == 11 }, 120)
        assertEquals(listOf(1 to false, 1 to true), packets.takeLast(2).map { it.index.toInt() to it.connected })
        assertTrue(pads.hasSlot(14))
        assertTrue(pads.key(12, Device.SOURCE_GAMEPAD, Key.KEYCODE_BUTTON_B, true, false, 130))
        assertEquals(2, packets.last().index.toInt())
        assertFalse(pads.move(11, 130, SunshinePadMotion(rightY = 9)))
    }

    @Test fun everyControllerButtonUsesItsOwnXInputBit() {
        connect()
        val keys = listOf(Key.KEYCODE_DPAD_UP, Key.KEYCODE_DPAD_DOWN, Key.KEYCODE_DPAD_LEFT,
            Key.KEYCODE_DPAD_RIGHT, Key.KEYCODE_BUTTON_START, Key.KEYCODE_BUTTON_SELECT,
            Key.KEYCODE_BUTTON_THUMBL, Key.KEYCODE_BUTTON_THUMBR, Key.KEYCODE_BUTTON_L1,
            Key.KEYCODE_BUTTON_R1, Key.KEYCODE_BUTTON_MODE, null, Key.KEYCODE_BUTTON_A,
            Key.KEYCODE_BUTTON_B, Key.KEYCODE_BUTTON_X, Key.KEYCODE_BUTTON_Y)
        keys.forEachIndexed { index, code ->
            if (code == null) return@forEachIndexed
            assertTrue(key(code))
            assertEquals(1u shl index, packets.last().buttons)
            assertTrue(key(code, false))
            assertEquals(0u, packets.last().buttons)
        }
    }

    @Test fun systemRangesApplyFlatClampInvertAndTriggerAliases() {
        assertEquals(0, stick.stick(.1f))
        assertEquals(0, stick.stick(-.05f))
        assertEquals(0, stick.stick(Float.NaN))
        assertEquals(0, SunshineAxis(0f, 0f, 0f).trigger(1f))
        assertEquals(128, SunshineAxis(-1f, 1f, 0f).trigger(0f))
        val profile = SunshinePadAxes(mapOf(
            Axis.AXIS_X to stick, Axis.AXIS_Y to stick, Axis.AXIS_Z to stick, Axis.AXIS_RZ to stick,
            Axis.AXIS_BRAKE to trigger, Axis.AXIS_GAS to trigger, Axis.AXIS_HAT_X to stick, Axis.AXIS_HAT_Y to stick,
        ))
        val raw = mapOf(Axis.AXIS_X to 2f, Axis.AXIS_Y to -1f, Axis.AXIS_Z to -2f, Axis.AXIS_RZ to 1f,
            Axis.AXIS_BRAKE to .5f, Axis.AXIS_GAS to 1f, Axis.AXIS_HAT_X to 1f, Axis.AXIS_HAT_Y to -1f)
        assertEquals(SunshinePadMotion(32767, 32767, -32767, -32767, 128, 255, 9),
            profile.read { raw.getValue(it) })
        val fallback = SunshinePadAxes(mapOf(Axis.AXIS_RX to stick, Axis.AXIS_RY to stick,
            Axis.AXIS_LTRIGGER to trigger, Axis.AXIS_RTRIGGER to trigger))
        assertEquals(SunshinePadMotion(0, 0, 32767, -32767, 255, 255), fallback.read { 1f })
    }

    @Test fun hatButtonsStickAndTriggersCombineWithoutDuplicatePackets() {
        connect()
        key(Key.KEYCODE_BUTTON_A)
        key(Key.KEYCODE_BUTTON_L2)
        assertEquals(255, packets.last().leftTrigger.toInt())
        pads.move(10, 110, SunshinePadMotion(leftTrigger = 74, hat = 1))
        assertEquals(74, packets.last().leftTrigger.toInt())
        assertEquals(0x1001u, packets.last().buttons)
        val count = packets.size
        key(Key.KEYCODE_DPAD_UP, source = Device.SOURCE_DPAD)
        pads.move(10, 111, SunshinePadMotion(leftTrigger = 74))
        key(Key.KEYCODE_BUTTON_L2, false)
        assertEquals(count, packets.size)
        key(Key.KEYCODE_DPAD_UP, false, Device.SOURCE_DPAD)
        assertEquals(0x1000u, packets.last().buttons)
        key(Key.KEYCODE_BUTTON_R2)
        assertEquals(255, packets.last().rightTrigger.toInt())
    }

    @Test fun duplicateTriggerKeyNeverOverridesAnalogZero() {
        val profile = SunshinePadAxes(mapOf(Axis.AXIS_LTRIGGER to trigger, Axis.AXIS_GAS to trigger))
        pads.sync(listOf(profile.device(10, "combined")), 100)
        assertTrue(key(Key.KEYCODE_BUTTON_L2))
        assertTrue(key(Key.KEYCODE_BUTTON_R2))
        assertEquals(1, packets.size)
        pads.move(10, 110, profile.read { .5f })
        assertEquals(128, packets.last().leftTrigger.toInt())
        assertEquals(128, packets.last().rightTrigger.toInt())
        pads.move(10, 120, profile.read { 0f })
        assertEquals(0, packets.last().leftTrigger.toInt())
        assertEquals(0, packets.last().rightTrigger.toInt())
        key(Key.KEYCODE_BUTTON_L2, false)
        key(Key.KEYCODE_BUTTON_R2, false)
        assertEquals(3, packets.size)
    }

    @Test fun focusLossPausesWithoutUnpluggingAndHeldAxesMustRecenterIndependently() {
        connect()
        key(Key.KEYCODE_BUTTON_A)
        val held = SunshinePadMotion(leftX = 4500, rightTrigger = 92, hat = 2)
        pads.move(10, 115, held)
        packets.clear()
        pads.pause(120)
        pads.pause(121)
        pads.sync(devices.take(1), 122, active = false)
        assertTrue(pads.hasSlot(10))
        assertEquals(GsGamepad(0u, true, 0u, 0u, 0u, 0, 0, 0, 0), packets.single())
        assertFalse(key(Key.KEYCODE_BUTTON_B, time = 130))
        assertFalse(pads.move(10, 140, SunshinePadMotion()))
        pads.sync(devices.take(1), 200, active = true)
        key(Key.KEYCODE_BUTTON_B, time = 130)
        pads.move(10, 180, SunshinePadMotion())
        pads.move(10, 205, held)
        assertEquals(1, packets.size)
        key(Key.KEYCODE_BUTTON_X, time = 206)
        pads.move(10, 207, held.copy(leftX = 0, rightY = 90))
        pads.move(10, 208, held.copy(leftX = -101, rightY = 90))
        assertEquals(GsGamepad(0u, true, 0x4000u, 0u, 0u, -101, 0, 0, 90), packets.last())
        pads.move(10, 209, SunshinePadMotion())
        pads.move(10, 210, held)
        assertEquals(GsGamepad(0u, true, 0x4002u, 0u, 92u, 4500, 0, 0, 0), packets.last())
        assertTrue(packets.all { it.connected })
    }

    @Test fun unplugWhilePausedRemovesOnlyThatSlotAndDefersNewDevicesUntilResume() {
        pads.sync(devices.take(2), 100)
        packets.clear()
        pads.pause(120)
        val remaining = devices.slice(1..2).reversed()
        pads.sync(remaining, 130, active = false)
        assertEquals(GsGamepad(0u, false, 0u, 0u, 0u, 0, 0, 0, 0), packets.single())
        assertFalse(pads.hasSlot(10))
        assertTrue(pads.hasSlot(11))
        assertFalse(pads.hasSlot(12))
        pads.sync(remaining, 160, active = true)
        assertTrue(pads.hasSlot(12))
        assertEquals(GsGamepad(0u, true, 0u, 0u, 0u, 0, 0, 0, 0), packets.last())
        assertEquals(2, packets.size)
        pads.pause(170)
        pads.disconnect()
        assertEquals(setOf(0, 1), packets.filterNot { it.connected }.takeLast(2).map { it.index.toInt() }.toSet())
        assertFalse(pads.hasSlot(11))
        assertFalse(pads.hasSlot(12))
    }

    @Test fun observationAndExitDisconnectAndDoNotReplayHeldInputs() {
        connect()
        key(Key.KEYCODE_BUTTON_X)
        pads.move(10, 120, SunshinePadMotion(leftX = 100, rightTrigger = 255))
        pads.disconnect()
        assertFalse(packets.last().connected)
        assertEquals(0u, packets.last().buttons)
        assertFalse(key(Key.KEYCODE_BUTTON_A))
        val count = packets.size
        pads.disconnect()
        assertEquals(count, packets.size)
        pads.sync(devices.take(1), 200)
        assertTrue(packets.last().connected)
        assertTrue(key(Key.KEYCODE_BUTTON_X, time = 101))
        assertTrue(pads.key(10, Device.SOURCE_GAMEPAD, Key.KEYCODE_BUTTON_X, true, true, 201))
        pads.move(10, 205, SunshinePadMotion(leftX = 100, rightY = 123, rightTrigger = 255))
        assertEquals(0u, packets.last().buttons)
        assertEquals(0, packets.last().leftX.toInt())
        assertEquals(123, packets.last().rightY.toInt())
        assertEquals(0, packets.last().rightTrigger.toInt())
        key(Key.KEYCODE_BUTTON_B, time = 207)
        assertEquals(0x2000u, packets.last().buttons)
        pads.move(10, 211, SunshinePadMotion(rightTrigger = 255))
        pads.move(10, 212, SunshinePadMotion(leftX = -700, rightTrigger = 220))
        assertEquals(-700, packets.last().leftX.toInt())
        assertEquals(0, packets.last().rightTrigger.toInt())
        pads.move(10, 219, SunshinePadMotion())
        pads.move(10, 220, SunshinePadMotion(rightTrigger = 200))
        assertEquals(200, packets.last().rightTrigger.toInt())
    }

    @Test fun neutralReleaseKeepsTheSlotAndFencesStaleMotion() {
        connect()
        key(Key.KEYCODE_BUTTON_START)
        pads.neutralize(400)
        assertTrue(pads.hasSlot(10))
        assertTrue(packets.last().connected)
        assertEquals(0u, packets.last().buttons)
        pads.move(10, 300, SunshinePadMotion(leftX = 55))
        assertEquals(0, packets.last().leftX.toInt())
        pads.move(10, 403, SunshinePadMotion(leftX = 99))
        assertEquals(99, packets.last().leftX.toInt())
    }
}
