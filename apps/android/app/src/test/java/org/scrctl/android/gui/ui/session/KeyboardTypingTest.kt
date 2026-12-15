package org.scrctl.android.gui.ui.session

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.scrctl.android.gui.session.KeyboardInput
import org.scrctl.android.gui.session.pressKeyboardKey

class KeyboardTypingTest {
    @Test fun validatesScalarsAndRejectsTheEntireInputBeforeSending() = runBlocking {
        assertEquals(TypingIssue.Empty, typingIssue(""))
        assertNull(typingIssue("😀".repeat(TYPING_LIMIT)))
        assertEquals(TypingIssue.TooLong, typingIssue("😀".repeat(TYPING_LIMIT) + "a"))
        val forbidden = listOf("\u0000", "\b", "\u001b", "\u007f", "\u0085", "\uD800", "\uDC00", "\u202e")
        val target = KeyboardInput { _, _ -> error("Unexpected key") }
        for (suffix in forbidden) {
            assertEquals(TypingIssue.InvalidCharacter, typingIssue("abc" + suffix))
            assertFalse(typeKeyboardText("abc" + suffix, target))
        }
        assertFalse(typeKeyboardText("a".repeat(TYPING_LIMIT + 1), target))
    }

    @Test fun normalizesCrLfAndPreservesTabsWhitespaceAndUnicode() = runBlocking {
        val keys = mutableListOf<Int>()
        val target = KeyboardInput { key, modifier ->
            assertNull(modifier)
            keys.add(key)
        }
        assertTrue(typeKeyboardText(" é\r\n\t\n\r中😀 ", target) {})
        assertEquals(
            listOf(32, 233, KEY_RETURN, KEY_TAB, KEY_RETURN, KEY_RETURN, 0x01004E2D, 0x0101F600, 32),
            keys,
        )
    }

    @Test fun usesShiftOnlyForUsUppercaseAndShiftedPunctuation() = runBlocking {
        val shifted = "ABCDEFGHIJKLMNOPQRSTUVWXYZ!@#$%^&*()_+{}|:\"<>?~"
        val ascii = (32..126).map(Int::toChar).joinToString("")
        val keys = mutableListOf<Pair<Int, Int?>>()
        val target = KeyboardInput { key, modifier -> keys.add(key to modifier) }
        assertTrue(typeKeyboardText(ascii, target) {})
        assertEquals(ascii.map { it.code to if (it in shifted) KEY_SHIFT else null }, keys)
    }

    @Test fun waitsForEachReleaseAndStopsWhenTheOriginalTargetExpires() = runBlocking {
        val events = mutableListOf<Pair<Int, Boolean>>()
        var connected = true
        val target = KeyboardInput { key, modifier ->
            pressKeyboardKey(key, modifier, { connected }) { symbol, down -> events.add(symbol to down) }
        }
        assertFalse(typeKeyboardText("Aabc", target) { connected = false })
        assertEquals(
            listOf(KEY_SHIFT to true, 'A'.code to true, 'A'.code to false, KEY_SHIFT to false),
            events,
        )
    }

    @Test fun cancelsBetweenShiftAndKeyDownWithoutLeavingShiftHeld() = runBlocking {
        val events = mutableListOf<Pair<Int, Boolean>>()
        assertFalse(pressKeyboardKey('!'.code, KEY_SHIFT, { events.isEmpty() }) { key, pressed ->
            events.add(key to pressed)
        })
        assertEquals(listOf(KEY_SHIFT to true, KEY_SHIFT to false), events)
    }

    @Test fun failureStillAttemptsToReleaseBothKeys() = runBlocking {
        val events = mutableListOf<Pair<Int, Boolean>>()
        val result = runCatching {
            pressKeyboardKey('+'.code, KEY_SHIFT, { true }) { key, down ->
                events.add(key to down)
                if (key == '+'.code && down) error("disconnected")
            }
        }
        assertTrue(result.isFailure)
        assertEquals(listOf(KEY_SHIFT to true, 43 to true, 43 to false, KEY_SHIFT to false), events)
    }
}
