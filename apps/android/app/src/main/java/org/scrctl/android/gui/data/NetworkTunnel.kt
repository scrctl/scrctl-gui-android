package org.scrctl.android.gui.data

import java.util.UUID
import org.json.JSONObject
import uniffi.rfb_ffi.NetworkCapability
import uniffi.rfb_ffi.NetworkTunnelKind
import uniffi.rfb_ffi.networkTunnelCapabilities

internal fun ConnectionProtocol.accepts(capabilities: Collection<NetworkCapability>): Boolean = when (this) {
    ConnectionProtocol.Vnc -> NetworkCapability.TCP_STREAM in capabilities
    ConnectionProtocol.SpiceTls -> NetworkCapability.TCP_STREAM in capabilities
    ConnectionProtocol.Proxmox -> NetworkCapability.TCP_STREAM in capabilities
    ConnectionProtocol.MacHighPerformance -> NetworkCapability.TCP_STREAM in capabilities &&
        NetworkCapability.UDP_DATAGRAMS in capabilities
    ConnectionProtocol.Unsupported -> false
}

internal fun ConnectionProtocol.accepts(kind: NetworkTunnelKind): Boolean =
    accepts(networkTunnelCapabilities(kind))

internal val NetworkTunnelKind.label: String
    get() = when (this) {
        NetworkTunnelKind.SSH -> "SSH"
        NetworkTunnelKind.WIRE_GUARD -> "WireGuard"
        NetworkTunnelKind.OPEN_VPN -> "OpenVPN"
    }

/** Stored once inside the encrypted library. A revision separates logins after edits. */
internal data class NetworkTunnel(
    val name: String,
    val id: String = UUID.randomUUID().toString(),
    val revision: String = UUID.randomUUID().toString(),
    val ssh: SshCredentials? = null,
    val wireGuardConfig: String? = null,
    val openVpnConfig: String? = null,
) {
    val kind: NetworkTunnelKind
        get() = when {
            ssh != null -> NetworkTunnelKind.SSH
            wireGuardConfig != null -> NetworkTunnelKind.WIRE_GUARD
            else -> NetworkTunnelKind.OPEN_VPN
        }

    init {
        require(id.isNotBlank() && name.isNotBlank() && revision.isNotBlank())
        require(listOfNotNull(ssh, wireGuardConfig, openVpnConfig).size == 1)
        require(wireGuardConfig?.isBlank() != true && openVpnConfig?.isBlank() != true)
        if (ssh != null) {
            require(ssh.host.isNotBlank() && ssh.username.isNotBlank() && ssh.port in 1..65535)
            require(ssh.authMode != SshAuthMode.PrivateKey || ssh.keyId.isNotBlank())
        }
    }

    fun encode(): JSONObject = JSONObject().put("id", id).put("name", name).put("revision", revision)
        .put("wireGuardConfig", wireGuardConfig).put("openVpnConfig", openVpnConfig)
        .put("ssh", ssh?.encode())

    companion object {
        fun decode(item: JSONObject) = NetworkTunnel(
            id = item.getString("id"), revision = item.getString("revision"), name = item.getString("name"),
            ssh = item.optJSONObject("ssh")?.toSshCredentials(),
            wireGuardConfig = item.optString("wireGuardConfig").takeIf(String::isNotBlank),
            openVpnConfig = item.optString("openVpnConfig").takeIf(String::isNotBlank),
        )
    }
}

internal fun SshCredentials.encode(): JSONObject = JSONObject()
    .put("host", host).put("username", username).put("password", password).put("port", port)
    .put("hostKeyFingerprint", hostKeyFingerprint).put("authMode", authMode.name).put("keyId", keyId)

internal fun JSONObject.toSshCredentials() = SshCredentials(
    host = optString("host"), username = optString("username"), password = optString("password"),
    port = optInt("port", SshCredentials.DEFAULT_SSH_PORT), hostKeyFingerprint = optString("hostKeyFingerprint"),
    authMode = SshAuthMode.valueOf(optString("authMode", SshAuthMode.Password.name)), keyId = optString("keyId"),
)

internal fun Connection.resolveTunnel(tunnels: List<NetworkTunnel>): NetworkTunnel? {
    val id = tunnelId ?: return null
    require(!hasInlineTunnel)
    val tunnel = requireNotNull(tunnels.singleOrNull { it.id == id })
    require(protocol.accepts(tunnel.kind))
    return tunnel
}

/** Resolve the legacy empty SSH host before making the configuration reusable. */
internal fun Connection.sharedTunnelDraft(): NetworkTunnel? {
    if (!hasInlineTunnel || tunnelId != null) return null
    return runCatching {
        NetworkTunnel(
            name = name.trim().ifBlank { host.trim() },
            ssh = ssh?.copy(host = ssh.host.ifBlank { host.trim() }),
            wireGuardConfig = wireGuardConfig?.takeIf(String::isNotBlank),
            openVpnConfig = openVpnConfig?.takeIf(String::isNotBlank),
        )
    }.getOrNull()
}
