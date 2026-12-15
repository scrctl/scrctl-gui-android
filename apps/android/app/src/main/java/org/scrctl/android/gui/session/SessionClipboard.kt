package org.scrctl.android.gui.session

internal class ClipboardEncodingException : IllegalArgumentException()

/** Text stays in memory for a single transport. The platform clipboard is read
 * only on explicit send or for foreground automatic sharing. */
internal class SessionClipboard(
    shared: Boolean,
    private val read: () -> String?,
    private val write: (String) -> Unit,
    private val manualOnly: Boolean = false,
    private val pushOnlyFallback: Boolean = true,
) {
    var shared: Boolean = shared && !manualOnly
        set(value) { field = value && !manualOnly }

    private var latestRemote: String? = null

    fun reset() {
        latestRemote = null
    }

    fun receive(text: String, focused: Boolean, requested: Boolean = false): Boolean {
        if (pushOnlyFallback || shared) latestRemote = text
        if (!focused || (!requested && !shared)) return false
        write(text)
        return true
    }

    fun localText(): String? = read()?.takeIf { it.isNotEmpty() }

    // The engine suppresses echoes against the current wire clipboard state.
    fun reply(focused: Boolean, suppressEcho: Boolean = false): String? =
        if (shared && focused) localText()?.takeUnless { suppressEcho && it == latestRemote } else null

    fun copyLatest(): Boolean {
        if (!pushOnlyFallback) return false
        val text = latestRemote ?: return false
        write(text)
        return true
    }
}
