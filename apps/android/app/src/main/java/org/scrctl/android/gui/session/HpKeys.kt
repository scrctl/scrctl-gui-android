package org.scrctl.android.gui.session

/** Map shared X11 keysyms onto physical Mac keys. Never release a user's held Shift. */
internal class HpKeys {
    private val held = mutableSetOf<Int>()
    fun clear() = held.clear()

    fun send(symbol: Int, down: Boolean, submit: (ByteArray) -> Unit) {
        val shiftedIndex = shifted.indexOf(symbol.toChar())
        val shiftedKey = symbol in 33..126 && shiftedIndex >= 0
        val base = if (shiftedKey) plain[shiftedIndex].code else symbol
        val code = codes[base] ?: return
        fun key(value: Int, pressed: Boolean) = submit(
            byteArrayOf(2, if (pressed) 1 else 0, 0, value.toByte(), 0, 0, 0, 0)
        )
        if (down) {
            if (shiftedKey && 0xffe1 !in held && held.none { it in 33..126 && it.toChar() in shifted }) key(56, true)
            held.add(symbol)
            key(code, true)
        } else if (held.remove(symbol)) {
            if (code != 56 || held.none { it in 33..126 && it.toChar() in shifted }) key(code, false)
            if (shiftedKey && 0xffe1 !in held && held.none { it in 33..126 && it.toChar() in shifted }) key(56, false)
        }
    }

    private companion object {
        const val plain = "abcdefghijklmnopqrstuvwxyz0123456789 -=[]\\;',./`"
        const val shifted = "ABCDEFGHIJKLMNOPQRSTUVWXYZ)!@#\$%^&*( _+{}|:\"<>?~"
        val codes = plain.map { it.code }.zip(listOf(
            0,11,8,2,14,3,5,4,34,38,40,37,46,45,31,35,12,15,1,17,32,9,13,7,16,6,
            29,18,19,20,21,23,22,26,28,25,49,27,24,33,30,42,41,39,43,47,44,50,
        )).toMap() + mapOf(
            0xff0d to 36, 0xff08 to 51, 0xff09 to 48, 0xff1b to 53, 0xffff to 117,
            0xffe1 to 56, 0xffe3 to 59, 0xffe9 to 58, 0xffeb to 55,
            0xffe2 to 60, 0xffe4 to 62, 0xffe5 to 57, 0xffe6 to 57,
            0xffe7 to 55, 0xffe8 to 54, 0xffea to 61, 0xffec to 54, 0xfe03 to 58,
            0xff0a to 36, 0xff0b to 71, 0xff50 to 115, 0xff58 to 115,
            0xff55 to 116, 0xff56 to 121, 0xff57 to 119, 0xff63 to 114, 0xff6a to 114,
            0xff7f to 71, 0xff8d to 76, 0xffaa to 67, 0xffab to 69, 0xffac to 65,
            0xffad to 78, 0xffae to 65, 0xffaf to 75, 0xffbd to 81,
            0xff51 to 123, 0xff52 to 126, 0xff53 to 124, 0xff54 to 125,
        ) + (0xffbe..0xffc9).zip(listOf(122,120,99,118,96,97,98,100,101,109,103,111)) +
            (0xffb0..0xffb9).zip(listOf(82,83,84,85,86,87,88,89,91,92))
    }
}

internal fun hpPasteRecord(text: String): ByteArray? {
    if (text.isEmpty() || text.length > 4088 || '\u0000' in text) return null
    val bytes = text.toByteArray(Charsets.UTF_8)
    if (bytes.size > 4088 || bytes.toString(Charsets.UTF_8) != text) return null
    return byteArrayOf(6, 0, 0, 0, 0, 0, (bytes.size shr 8).toByte(), bytes.size.toByte()) + bytes
}
