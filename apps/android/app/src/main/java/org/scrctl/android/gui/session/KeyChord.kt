package org.scrctl.android.gui.session

/** Enqueue the modifier and key transitions on the session's ordered input path. */
internal inline fun sendChord(keysym: Int, modifiers: List<Int>, send: (Int, Boolean) -> Unit) {
    for (modifier in modifiers) send(modifier, true)
    send(keysym, true)
    send(keysym, false)
    for (modifier in modifiers.asReversed()) send(modifier, false)
}

/** A completed stroke means the ordered writer accepted it, not that the server displayed it. */
fun interface KeyboardInput {
    suspend fun press(keysym: Int, modifier: Int?): Boolean
}

/** One input-queue command. Cancellation stops new presses, never the matching releases. */
internal suspend fun pressKeyboardKey(
    keysym: Int,
    modifier: Int?,
    active: () -> Boolean,
    send: suspend (Int, Boolean) -> Unit,
): Boolean {
    if (!active()) return false
    try {
        if (modifier != null) send(modifier, true)
        if (!active()) return false
        try {
            send(keysym, true)
        } finally {
            send(keysym, false)
        }
    } finally {
        if (modifier != null) send(modifier, false)
    }
    return true
}
