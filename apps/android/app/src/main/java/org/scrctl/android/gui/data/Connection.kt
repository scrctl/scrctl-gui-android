package org.scrctl.android.gui.data

import java.util.UUID

/** Explicit card colours; `null` on a connection keeps the name-derived colour. */
enum class ConnectionAccent {
    Teal,
    Rose,
    Indigo,
    Amber,
    Slate,
    Violet,
    Emerald,
    Sky,
}

/** Account/profile types stay stable. Multiple sources can open the same engine. */
internal enum class Engine {
    Vnc, MacHighPerformance, Spice, Sunshine, Xdb;

    val available: Boolean
        get() = when (this) {
            Vnc, MacHighPerformance, Spice -> true
            Sunshine -> SunshineDecoders.avc
            Xdb -> android.os.Process.is64Bit() && android.os.Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a"
        }
}

enum class ConnectionProtocol {
    Vnc, SpiceTls, Proxmox, MacHighPerformance, Sunshine, Unsupported;

    val storedName: String get() = if (this == Sunshine) "sunshine" else name

    internal val engine: Engine?
        get() = when (this) {
            Vnc -> Engine.Vnc
            MacHighPerformance -> Engine.MacHighPerformance
            SpiceTls, Proxmox -> Engine.Spice
            Sunshine -> Engine.Sunshine
            Unsupported -> null
        }

    companion object {
        fun fromStored(value: String): ConnectionProtocol =
            if (value.isBlank()) Vnc else entries.firstOrNull { it.storedName == value || it.name == value } ?: Unsupported
    }
}

data class Connection(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val accent: ConnectionAccent? = null,
    val host: String,
    val port: Int = DEFAULT_VNC_PORT,
    val username: String = "",
    val vncPassword: String = "",
    val ssh: SshCredentials? = null,
    /** Full wg-quick configuration text; routes the session through userspace WireGuard. */
    val wireGuardConfig: String? = null,
    /** Full .ovpn profile text; routes the session through userspace OpenVPN. */
    val openVpnConfig: String? = null,
    /** Streaming quality for this device. */
    val quality: QualityPreset = QualityPreset.Default,
    val frameUpdatePolicy: FrameUpdatePolicy = FrameUpdatePolicy.Auto,
    /** Two-finger pinch magnifies the remote image; off reserves two fingers for scrolling. */
    val zoomEnabled: Boolean = true,
    val remoteScalePercent: Int = 100,
    val lastConnectedAt: Long? = null,
    /** User-created library folder, when the connection belongs to one. */
    val groupId: String? = null,
    val startInObserveMode: Boolean = false,
    val rememberSelectedDisplay: Boolean = true,
    val preferredDisplayId: Int? = null,
    val platform: RemotePlatform = RemotePlatform.Other,
    val disconnectAction: DisconnectAction = DisconnectAction.None,
    val sharedClipboard: Boolean = true,
    val keepScreenAwake: Boolean = false,
    val protocol: ConnectionProtocol = ConnectionProtocol.Vnc,
    val spiceCaPem: String? = null,
    val proxmoxVmId: Int? = null,
    val proxmoxFingerprint: String? = null,
    val proxmoxPassword: String = "",
    val tunnelId: String? = null,
    val hpBandwidth: Int = 0,
    val hpSize: String = "fit",
    val hpPassword: String = "",
    val hpTunnelRevision: String? = null,
    val sunshineProfile: SunshineProfile = SunshineProfile.FullHd,
    val sunshineAudio: Boolean = true,
    val sunshineHevc: Boolean = false,
) {
    // Keep the selected route, including legacy inline VPN profiles. Never reuse login passwords.
    internal fun duplicate(copyName: String) = copy(
        id = UUID.randomUUID().toString(),
        name = copyName,
        lastConnectedAt = null,
        vncPassword = "",
        proxmoxPassword = "",
        hpPassword = "",
        ssh = ssh?.copy(password = ""),
    )

    val isHp: Boolean get() = protocol.engine == Engine.MacHighPerformance
    val isSunshine: Boolean get() = protocol == ConnectionProtocol.Sunshine
    val isProxmox: Boolean get() = protocol == ConnectionProtocol.Proxmox
    val isSpice: Boolean get() = protocol.engine == Engine.Spice

    val hasInlineTunnel: Boolean
        get() = ssh != null || !wireGuardConfig.isNullOrBlank() || !openVpnConfig.isNullOrBlank()
    val unsupportedSpiceTunnel: Boolean
        get() = (isSpice || tunnelId != null) && hasInlineTunnel

    val address: String
        get() = when {
            isSunshine -> "Sunshine · ${sunshineAddress(host, port) ?: host}"
            isHp -> "Mac HP · $host"
            isProxmox -> "PVE · VM $proxmoxVmId · $host:$port"
            isSpice -> "SPICE TLS · $host:$port"
            else -> "$host:$port"
        }

    companion object {
        const val DEFAULT_SUNSHINE_PORT = 47989
        const val DEFAULT_VNC_PORT = 5900
        const val DEFAULT_SPICE_TLS_PORT = 5901
        const val DEFAULT_PROXMOX_PORT = 8006
    }
}

internal fun looksLikeSpiceCa(text: String): Boolean {
    val pem = text.trim()
    return pem.isEmpty() || (pem.startsWith("-----BEGIN CERTIFICATE-----") &&
        pem.endsWith("-----END CERTIFICATE-----") && "PRIVATE KEY" !in pem)
}

internal fun Connection.sameEndpoint(other: Connection): Boolean =
    protocol == other.protocol && port == other.port &&
        (!isSunshine || (sunshineEndpoint != null && sunshineEndpoint == other.sunshineEndpoint)) &&
        (!isHp || (username == other.username && tunnelId == other.tunnelId &&
            hpTunnelRevision == other.hpTunnelRevision)) &&
        (!isProxmox || (proxmoxVmId == other.proxmoxVmId && username == other.username &&
            tunnelId == other.tunnelId && proxmoxFingerprint == other.proxmoxFingerprint)) &&
        host.trim().removeSuffix(".").equals(other.host.trim().removeSuffix("."), ignoreCase = true)

/** A supplied account must match before using a saved server's password and tunnel. */
internal fun List<Connection>.matchingEndpoint(target: Connection): Connection? = firstOrNull {
    it.sameEndpoint(target) && (target.username.isEmpty() || it.username == target.username)
}
enum class SessionPointerMode { Direct, Trackpad, Hybrid }

enum class RemotePlatform { MacOS, Windows, Linux, Unix, Other }

data class ConnectionGroup(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
)

/** How the library orders saved connections. */
enum class LibrarySortOrder { Manual, Az, Za, Recent }

/** Applies the chosen library order; manual keeps the stored sequence. */
fun List<Connection>.sortedForLibrary(sort: LibrarySortOrder): List<Connection> = when (sort) {
    LibrarySortOrder.Manual -> this
    LibrarySortOrder.Az -> sortedWith(
        compareBy(String.CASE_INSENSITIVE_ORDER) { connection: Connection -> connection.name },
    )
    LibrarySortOrder.Za -> sortedWith(
        compareByDescending(String.CASE_INSENSITIVE_ORDER) { connection: Connection -> connection.name },
    )
    LibrarySortOrder.Recent -> sortedByDescending { it.lastConnectedAt ?: 0L }
}

data class SshCredentials(
    val host: String = "",
    val username: String,
    val password: String = "",
    val port: Int = DEFAULT_SSH_PORT,
    val hostKeyFingerprint: String = "",
    val authMode: SshAuthMode = SshAuthMode.Password,
    val keyId: String = "",
) {
    companion object {
        const val DEFAULT_SSH_PORT = 22
    }
}

internal fun privateMacAddress(value: String): Boolean {
    val octets = value.split('.').map {
        val v = it.toIntOrNull() ?: return false
        if (it != v.toString() || v !in 0..255) return false
        v
    }
    return octets.size == 4 && (octets[0] == 10 || (octets[0] == 172 && octets[1] in 16..31) ||
        (octets[0] == 192 && octets[1] == 168))
}

internal fun validHpField(value: String) = value.isNotBlank() && '\u0000' !in value && value.toByteArray().size <= 63
