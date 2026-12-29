package org.scrctl.android.gui.session

import org.junit.Assert.*
import org.junit.Test

class SunshineInputTest {
    private val keyboard = SunshineKeys()
    private val keys = mutableListOf<Triple<Int, Boolean, Int>>()
    private val text = mutableListOf<String>()

    @Test fun textIsAcceptedOrRejectedAsOneUtf8Commit() {
        assertTrue(validSunshineText("你好\n桌面\t👍"))
        assertTrue(validSunshineText("😀".repeat(1024)))
        assertFalse(validSunshineText("😀".repeat(1024) + "x"))
        assertFalse(validSunshineText("x".repeat(4097)))
        assertFalse(validSunshineText("x\u0000y"))
        assertFalse(validSunshineText("x\ud800y"))
        assertFalse(validSunshineText(""))
    }

    private fun send(key: Int, down: Boolean) = keyboard.send(
        key, down, { vk, pressed, flags -> keys += Triple(vk.toInt(), pressed, flags.toInt()) }, text::add,
    )

    @Test fun commandsUsePhysicalKeysAndLiveModifierFlags() {
        for (key in listOf(0xffe3, 0xffe9, 0xffff)) send(key, true)
        for (key in listOf(0xffff, 0xffe9, 0xffe3)) send(key, false)
        assertEquals(listOf(
            Triple(0xa2, true, 2), Triple(0xa4, true, 6), Triple(0x2e, true, 6),
            Triple(0x2e, false, 6), Triple(0xa4, false, 2), Triple(0xa2, false, 0),
        ), keys)
    }

    @Test fun shiftedKeysShareShiftAndNeverReleaseTheUsersShift() {
        send('!'.code, true)
        send('A'.code, true)
        send('!'.code, false)
        send('A'.code, false)
        assertEquals(listOf(
            Triple(0xa0, true, 1), Triple(0x31, true, 1), Triple(0x41, true, 1),
            Triple(0x31, false, 1), Triple(0x41, false, 1), Triple(0xa0, false, 0),
        ), keys)
        keys.clear()
        send(0xffe2, true)
        send('?'.code, true)
        send('?'.code, false)
        send(0xffe2, false)
        assertEquals(listOf(
            Triple(0xa1, true, 1), Triple(0xbf, true, 1), Triple(0xbf, false, 1), Triple(0xa1, false, 0),
        ), keys)
    }

    @Test fun unicodeIsSentOnceAndInvalidInputIsIgnored() {
        for (symbol in listOf(0xe9, 0x01004e2d, 0x0101f600, 0x0100d800, 0x01110000, 0x0100007f)) {
            send(symbol, true)
            send(symbol, false)
        }
        assertEquals(listOf("é", "中", "😀"), text)
        assertTrue(keys.isEmpty())
    }

    @Test fun releasingInputForgetsTheOldTransport() {
        send(0xffeb, true)
        send(0x01004e2d, true)
        keyboard.clear()
        send(0xffeb, false)
        send('l'.code, true)
        assertTrue(text.isEmpty())
        assertEquals(listOf(Triple(0x5b, true, 8), Triple(0x4c, true, 0)), keys)
    }

    @Test fun physicalModifiersKeepTheirSideAndCombinedFlags() {
        send(0xffe3, true)
        send(0xffe4, true)
        send(0xffe3, false)
        send(0xffe2, true)
        send('a'.code, true)
        send('a'.code, false)
        send(0xffe2, false)
        send(0xffe4, false)
        assertEquals(listOf(
            Triple(0xa2, true, 2), Triple(0xa3, true, 2), Triple(0xa2, false, 2),
            Triple(0xa1, true, 3), Triple(0x41, true, 3), Triple(0x41, false, 3),
            Triple(0xa1, false, 2), Triple(0xa3, false, 0),
        ), keys)
    }

    @Test fun mouseSideButtonsDoNotProduceWheelEventsOrSpuriousChords() {
        val pointer = SunshinePointer(1280, 720)
        val buttons = mutableListOf<Pair<Int, Boolean>>()
        for (mask in listOf(16, null, 8, 0)) {
            pointer.move(100, 200, mask, { _, _, _, _ -> }) { button, pressed ->
                buttons += button.toInt() to pressed
            }
        }
        assertEquals(listOf(5 to true, 5 to false, 4 to true, 4 to false), buttons)
    }

    @Test fun mouseDiffsButtonsAndReleasesADragOutsideThePicture() {
        val pointer = SunshinePointer(1920, 1080)
        val moves = mutableListOf<Pair<Int, Int>>()
        val buttons = mutableListOf<Pair<Int, Boolean>>()
        fun move(x: Int, y: Int, mask: Int?) = pointer.move(
            x, y, mask,
            { px, py, w, h ->
                assertEquals(1920, w.toInt())
                assertEquals(1080, h.toInt())
                moves += px.toInt() to py.toInt()
            },
            { button, pressed -> buttons += button.toInt() to pressed },
        )
        assertFalse(move(-1, 500, 1))
        assertTrue(move(0, 0, 4))
        assertTrue(move(4, 4, 4))
        assertTrue(move(5, 10, null))
        assertTrue(move(1919, 1079, 6))
        assertFalse(move(1920, 1000, 1))
        assertEquals(listOf(0 to 0, 4 to 4, 5 to 10, 1919 to 1079), moves)
        assertEquals(listOf(3 to true, 2 to true, 2 to false, 3 to false), buttons)
    }
}
