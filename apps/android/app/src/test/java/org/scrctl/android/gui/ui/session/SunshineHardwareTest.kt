package org.scrctl.android.gui.ui.session

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SunshineHardwareTest {
    @Test fun keysUseTheSameUnshiftedSymbolForDownAndUp() {
        assertEquals('w'.code, sunshineHardwareKeysym(KeyEvent.KEYCODE_W))
        assertEquals('1'.code, sunshineHardwareKeysym(KeyEvent.KEYCODE_1))
        assertEquals('/'.code, sunshineHardwareKeysym(KeyEvent.KEYCODE_SLASH))
        assertEquals(0xffe1, sunshineHardwareKeysym(KeyEvent.KEYCODE_SHIFT_LEFT))
        assertEquals(0xffe2, sunshineHardwareKeysym(KeyEvent.KEYCODE_SHIFT_RIGHT))
        assertEquals(0xffc9, sunshineHardwareKeysym(KeyEvent.KEYCODE_F12))
        assertEquals(0xffff, sunshineHardwareKeysym(KeyEvent.KEYCODE_FORWARD_DEL))
    }

    @Test fun androidNavigationAndVolumeStayLocal() {
        for (code in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_APP_SWITCH)) {
            assertNull(sunshineHardwareKeysym(code))
        }
    }

    @Test fun newInputHandlerCannotRestoreButtonsHeldDuringAPause() {
        val buttons = SunshineMouseButtons()
        assertEquals(0, buttons.update(1, true, press = false))
        assertEquals(4, buttons.update(5, true, press = true))
        assertEquals(0, buttons.update(0, true, press = false))
        assertEquals(1, buttons.update(1, true, press = true))
    }

    @Test fun buttonPressedOutsideThePictureCannotStartRemoteDrag() {
        val buttons = SunshineMouseButtons()
        assertEquals(0, buttons.update(1, false, press = true))
        assertEquals(0, buttons.update(1, true, press = false))
        assertEquals(4, buttons.update(5, true, press = true))
        assertEquals(4, buttons.update(5, false, press = false))
        assertEquals(0, buttons.update(0, false, press = false))
        assertEquals(17, buttons.update(17, true, press = true))
        assertEquals(1, buttons.update(1, false, press = false))
        assertEquals(0, buttons.update(0, true, press = false))
    }
}
