package org.scrctl.android.gui.session

import android.content.Context
import org.scrctl.android.gui.data.ConnectionProtocol
import org.scrctl.android.gui.data.ConnectionStore
import org.scrctl.android.gui.data.NetworkTunnel
import org.scrctl.android.gui.data.SshAuthMode
import org.scrctl.android.gui.data.SshCredentials
import org.scrctl.android.gui.data.SshKey
import org.scrctl.android.gui.data.SshKeyStore
import org.scrctl.android.gui.data.accepts
import uniffi.rfb_ffi.NetworkRoute
import uniffi.rfb_ffi.SshAuthConfig
import uniffi.rfb_ffi.TunnelSpec
import uniffi.rfb_ffi.openNetworkTunnel

internal fun SshCredentials.authentication(key: SshKey?): SshAuthConfig = when (authMode) {
    SshAuthMode.Password -> SshAuthConfig.Password(password)
    SshAuthMode.PrivateKey -> {
        require(key != null && key.id == keyId)
        SshAuthConfig.PrivateKey(key.privateKeyPem, key.passphrase.ifBlank { null })
    }
}

internal suspend fun NetworkTunnel.openRoute(context: Context): NetworkRoute {
    val spec = when {
        ssh != null -> {
            val key = if (ssh.authMode == SshAuthMode.PrivateKey) SshKeyStore(context).find(ssh.keyId) else null
            TunnelSpec.Ssh(ssh.host, ssh.port.toUShort(), ssh.username, ssh.authentication(key),
                ssh.hostKeyFingerprint.ifBlank { null })
        }
        wireGuardConfig != null -> TunnelSpec.WireGuard(wireGuardConfig)
        else -> TunnelSpec.OpenVpn(requireNotNull(openVpnConfig))
    }
    return openNetworkTunnel(spec)
}

internal fun ProxmoxAccount.resolveTunnel(context: Context): NetworkTunnel? {
    if (tunnelId == null) return null
    val tunnel = requireNotNull(ConnectionStore.shared(context).tunnels.value.singleOrNull {
        it.id == tunnelId && it.revision == tunnelRevision
    })
    require(ConnectionProtocol.Proxmox.accepts(tunnel.kind))
    return tunnel
}
