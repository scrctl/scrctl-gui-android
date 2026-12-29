package org.scrctl.android.gui.session

/** Validate the whole IME commit against Core's byte limit before enqueueing any text. */
internal fun validSunshineText(text: String): Boolean {
    if (text.isEmpty() || text.length > 4096 || '\u0000' in text) return false
    val bytes = text.toByteArray()
    return bytes.size <= 4096 && bytes.decodeToString() == text
}

/** The canvas already maps taps, zoom and trackpad movement into framebuffer pixels. */
internal class SunshinePointer(private val width: Int, private val height: Int) {
    private var buttons = 0

    fun clear() { buttons = 0 }

    fun move(
        x: Int, y: Int, mask: Int?,
        absolute: (UShort, UShort, UShort, UShort) -> Unit,
        button: (UByte, Boolean) -> Unit,
    ): Boolean {
        val inside = x in 0 until width && y in 0 until height
        if (inside) absolute(x.toUShort(), y.toUShort(), width.toUShort(), height.toUShort())
        // Scrolling preserves all held buttons. A release outside the picture
        // must still end a drag, but must never start one on the black bars.
        if (mask != null) {
            val next = mask and (if (inside) 0x1f else buttons)
            val changes = next xor buttons
            // Left/middle/right use the canvas's RFB bit order. Physical mice also expose
            // back/forward in bits 3/4. Wheel events arrive independently via sendWheel.
            fun change(bits: Int, pressed: Boolean) {
                for (index in 0..4) {
                    if (bits and (1 shl index) != 0) button((index + 1).toUByte(), pressed)
                }
            }
            change(changes and buttons, false)
            change(changes and next, true)
            buttons = next
        }
        return inside
    }
}

/** X11 symbols from the shared toolbar and keyboard, mapped to Windows virtual keys. */
internal class SunshineKeys {
    private val held = mutableMapOf<Int, Stroke>()
    private val down = mutableSetOf<Int>()

    fun clear() {
        held.clear()
        down.clear()
    }

    fun send(
        symbol: Int, pressed: Boolean,
        key: (UShort, Boolean, UByte) -> Unit,
        text: (String) -> Unit,
    ) {
        val stroke = strokes[symbol]
        if (stroke == null) {
            if (!pressed || down.isNotEmpty()) return
            val code = when (symbol) {
                in 0xa0..0xff -> symbol
                in 0x01000020..0x0110ffff -> symbol and 0xffffff
                else -> return
            }
            if (code !in 0xd800..0xdfff && !Character.isISOControl(code)) {
                text(String(Character.toChars(code)))
            }
            return
        }
        fun change(vk: Int, active: Boolean) {
            val changed = if (active) down.add(vk) else down.remove(vk)
            if (!changed) return
            val modifiers = down.fold(0) { mask, code -> mask or modifier(code) }
            key(vk.toUShort(), active, modifiers.toUByte())
        }
        if (pressed) {
            held[symbol] = stroke
            if (stroke.shift && down.none { modifier(it) == 1 }) change(LEFT_SHIFT, true)
            change(stroke.vk, true)
        } else if (held.remove(symbol) != null) {
            if (modifier(stroke.vk) != 1 && held.values.none { it.vk == stroke.vk }) {
                change(stroke.vk, false)
            }
            // Overlapping shifted characters can share one synthetic Shift.
            // Keep a real Shift held until its own up event.
            if (held.values.none { it.shift }) {
                for (code in LEFT_SHIFT..RIGHT_SHIFT) {
                    if (held.values.none { it.vk == code }) change(code, false)
                }
            }
        }
    }

    private data class Stroke(val vk: Int, val shift: Boolean = false)

    private companion object {
        const val LEFT_SHIFT = 0xa0
        const val RIGHT_SHIFT = 0xa1
        fun modifier(vk: Int) = when (vk) {
            LEFT_SHIFT, RIGHT_SHIFT -> 1
            0xa2, 0xa3 -> 2
            0xa4, 0xa5 -> 4
            0x5b, 0x5c -> 8
            else -> 0
        }

        val strokes = buildMap {
            fun pair(plain: Char, shifted: Char, vk: Int) {
                put(plain.code, Stroke(vk))
                put(shifted.code, Stroke(vk, true))
            }
            for (letter in 'a'..'z') pair(letter, letter.uppercaseChar(), letter.uppercaseChar().code)
            for (number in 0..9) pair('0' + number, ")!@#\$%^&*("[number], '0'.code + number)
            pair(';', ':', 0xba)
            pair('=', '+', 0xbb)
            pair(',', '<', 0xbc)
            pair('-', '_', 0xbd)
            pair('.', '>', 0xbe)
            pair('/', '?', 0xbf)
            pair('`', '~', 0xc0)
            pair('[', '{', 0xdb)
            pair('\\', '|', 0xdc)
            pair(']', '}', 0xdd)
            pair('\'', '"', 0xde)

            mapOf(
                0x20 to 0x20, 0xff08 to 0x08, 0xff09 to 0x09, 0xff0d to 0x0d,
                0xff13 to 0x13, 0xff14 to 0x91, 0xff1b to 0x1b, 0xffff to 0x2e,
                0xff50 to 0x24, 0xff51 to 0x25, 0xff52 to 0x26, 0xff53 to 0x27,
                0xff54 to 0x28, 0xff55 to 0x21, 0xff56 to 0x22, 0xff57 to 0x23,
                0xff61 to 0x2c, 0xff63 to 0x2d, 0xff67 to 0x5d, 0xff7f to 0x90,
                0xff8d to 0x0d, 0xffaa to 0x6a, 0xffab to 0x6b, 0xffac to 0x6c,
                0xffad to 0x6d, 0xffae to 0x6e, 0xffaf to 0x6f,
                0xffe1 to LEFT_SHIFT, 0xffe2 to RIGHT_SHIFT, 0xffe3 to 0xa2, 0xffe4 to 0xa3,
                0xffe5 to 0x14, 0xffe7 to 0x5b, 0xffe8 to 0x5c, 0xffe9 to 0xa4,
                0xffea to 0xa5, 0xffeb to 0x5b, 0xffec to 0x5c, 0xfe03 to 0xa5,
            ).forEach { (symbol, vk) -> put(symbol, Stroke(vk)) }
            repeat(10) { put(0xffb0 + it, Stroke(0x60 + it)) }
            repeat(24) { put(0xffbe + it, Stroke(0x70 + it)) }
        }
    }
}
