package org.scrctl.android.gui.data

import java.net.URI

enum class SunshineProfile(val width: Int, val height: Int, val fps: Int, val bitrateKbps: Int) {
    FullHd(1920, 1080, 60, 20_000),
    Hd(1280, 720, 30, 8_000),
}

internal data class SunshineEndpoint(val host: String, val port: Int) {
    val address: String get() = if (':' in host) "[$host]:$port" else "$host:$port"
}

/** Keep the HTTP port in the pinning key. An IPv6 literal with a port must be bracketed. */
internal fun parseSunshineEndpoint(raw: String): SunshineEndpoint? {
    val input = raw.trim()
    if (input.isEmpty() || input.any { it.isWhitespace() || it in "@/?#%\\" } || input.endsWith(':') && !input.endsWith("::")) return null
    val authority = if (!input.startsWith('[') && input.count { it == ':' } > 1) "[$input]" else input
    val uri = runCatching { URI("sunshine://$authority") }.getOrNull() ?: return null
    val host = uri.host?.removeSurrounding("[", "]")?.lowercase() ?: return null
    if (host.isEmpty() || host.length > 254 || host.any { it.code > 127 }) return null
    if (':' !in host && host.removeSuffix(".").split('.').any { it.length !in 1..63 }) return null
    val port = if (uri.port == -1) Connection.DEFAULT_SUNSHINE_PORT else uri.port
    if (port !in 1..65535) return null
    return SunshineEndpoint(host, port)
}

internal fun sunshineAddress(host: String, port: Int): String? {
    val literal = host.trim().removeSurrounding("[", "]")
    val endpoint = SunshineEndpoint(literal, port)
    return parseSunshineEndpoint(endpoint.address)?.address
}

internal val Connection.sunshineEndpoint: String?
    get() = if (!isSunshine || tunnelId != null || hasInlineTunnel) null else sunshineAddress(host, port)

/** An existing stream can be resumed only by selecting that exact application ID. */
internal data class SunshineApp(val id: UInt, val title: String)
internal class SunshineApps(val running: UInt, apps: List<SunshineApp>) {
    val choices: List<SunshineApp> = buildList {
        if (running != 0u) add(apps.firstOrNull { it.id == running } ?: SunshineApp(running, ""))
        addAll(apps.filter { it.id != 0u && it.id != running }.distinctBy { it.id })
    }

    fun selectable(id: UInt): Boolean =
        (running == 0u || id == running) && choices.any { it.id == id }
}
