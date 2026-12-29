package org.scrctl.android.gui.ui.library

import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.ConnectionProtocol
import org.scrctl.android.gui.data.RemotePlatform
import org.scrctl.android.gui.data.privateMacAddress
import org.scrctl.android.gui.data.parseSunshineEndpoint
import org.scrctl.android.gui.data.validHpField
import java.net.URI

internal data class QuickConnectTarget(val host: String, val port: Int, val username: String?)

internal fun parseQuickSunshine(raw: String): Connection? = parseSunshineEndpoint(raw)?.let {
    Connection(
        name = it.host, host = it.host, port = it.port, protocol = ConnectionProtocol.Sunshine,
        sharedClipboard = false, rememberSelectedDisplay = false,
    )
}

internal fun parseQuickConnectUrl(raw: String): QuickConnectTarget? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val withScheme = if (trimmed.contains("://")) trimmed else "vnc://$trimmed"
    val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
    if (!uri.scheme.equals("vnc", ignoreCase = true)) return null
    val host = uri.host?.removeSurrounding("[", "]")?.takeIf { it.isNotBlank() } ?: return null
    val port = if (uri.port == -1) Connection.DEFAULT_VNC_PORT else uri.port
    if (port !in 1..65535) return null
    val username = uri.userInfo?.substringBefore(':')?.takeIf { it.isNotBlank() }
    return QuickConnectTarget(host, port, username)
}

internal data class QuickDraft(val address: String = "", val user: String = "") {
    fun vnc(): QuickConnectTarget? = parseQuickConnectUrl(address)?.let {
        it.copy(username = it.username ?: user.trim().ifBlank { null })
    }

    // Do not rewrite text while the IME is composing a URL.
    fun resolved(hp: Boolean): QuickDraft {
        val raw = address
        if (hp) {
            val pasted = parseQuickHp(raw)
            return if (pasted == null) this else QuickDraft(pasted.host, pasted.username)
        }
        val parsed = parseQuickConnectUrl(raw)
        if (parsed?.username == null) return this
        // Keep the original port, including explicit 5900, and IPv6 brackets.
        val scheme = if (raw.trim().startsWith("vnc://", true)) "vnc://" else ""
        return QuickDraft(scheme + raw.trim().substringAfter('@'), parsed.username)
    }

    fun toHp(): QuickDraft {
        val target = vnc()
        return QuickDraft(target?.host ?: address.substringAfter("://").substringAfterLast('@'),
            target?.username ?: user)
    }

    fun hp(): Connection? = parseQuickHp("${user.trim()}@${address.trim()}")
}

internal fun parseQuickHp(raw: String): Connection? {
    // Some Chinese IMEs emit full-width punctuation even for a URI field.
    val parts = raw.trim().split('@', '＠')
    if (parts.size != 2 || !privateMacAddress(parts[1]) || !validHpField(parts[0]) ||
        parts[0].any { it.isWhitespace() || it in "/:?#" }) return null
    return Connection(name = parts[1], host = parts[1], username = parts[0],
        protocol = ConnectionProtocol.MacHighPerformance, platform = RemotePlatform.MacOS,
        sharedClipboard = false)
}

internal fun quickAddressWithUser(raw: String, hp: Boolean, username: String): String {
    val address = raw.trim()
    val scheme = if (!hp && address.startsWith("vnc://", ignoreCase = true)) address.take(6) else ""
    val endpoint = address.drop(scheme.length).substringAfterLast('@').substringAfterLast('＠')
    val user = if (hp) username else java.net.URLEncoder.encode(username, "UTF-8").replace("+", "%20")
    return "$scheme$user@$endpoint"
}
