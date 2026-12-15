package org.scrctl.android.gui.ui.session

import kotlinx.coroutines.delay
import org.scrctl.android.gui.session.KeyboardInput

internal const val TYPING_LIMIT = 4096
private const val KEY_INTERVAL_MS = 12L
private const val US_SHIFTED = "!@#$%^&*()_+{}|:\"<>?~"

internal enum class TypingIssue { Empty, TooLong, InvalidCharacter }

/** Validate the whole preview before sending anything. Count scalar values, not UTF-16 units. */
internal fun typingIssue(text: String): TypingIssue? {
    if (text.isEmpty()) return TypingIssue.Empty
    if (text.length > TYPING_LIMIT * 2) return TypingIssue.TooLong
    var index = 0
    var count = 0
    while (index < text.length) {
        if (++count > TYPING_LIMIT) return TypingIssue.TooLong
        val code = text.codePointAt(index)
        if (code != '\r'.code && code != '\n'.code && code != '\t'.code &&
            (Character.isISOControl(code) || code in 0xD800..0xDFFF ||
                code in 0x2028..0x202E || code in 0x2066..0x2069)
        ) return TypingIssue.InvalidCharacter
        index += Character.charCount(code)
    }
    return null
}

internal suspend fun typeKeyboardText(
    text: String,
    target: KeyboardInput,
    pace: suspend () -> Unit = { delay(KEY_INTERVAL_MS) },
): Boolean {
    if (typingIssue(text) != null) return false
    var index = 0
    while (index < text.length) {
        val code = text.codePointAt(index)
        index += Character.charCount(code)
        if (code == '\r'.code && text.getOrNull(index) == '\n') index++
        // Use the actual X11 symbol and the Shift state of a US keyboard. Some
        // virtual consoles map the symbol to a physical key without pressing Shift.
        val shift = code in 'A'.code..'Z'.code || (code < 128 && code.toChar() in US_SHIFTED)
        if (!target.press(x11Keysym(code), if (shift) KEY_SHIFT else null)) return false
        if (index < text.length) pace()
    }
    return true
}
