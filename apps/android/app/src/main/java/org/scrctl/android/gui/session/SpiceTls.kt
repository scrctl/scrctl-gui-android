package org.scrctl.android.gui.session

import androidx.annotation.StringRes
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.ConnectionProtocol
import org.scrctl.android.gui.data.looksLikeSpiceCa

/** Also validate stored profiles before a retry or a launch from a separate window. */
@StringRes
internal fun Connection.protocolError(): Int? = when {
    protocol == ConnectionProtocol.Unsupported -> R.string.protocol_unsupported
    unsupportedSpiceTunnel -> R.string.spice_tunnel_unsupported
    isSpice && port !in 1..65535 -> R.string.editor_error_port
    isProxmox && ((proxmoxVmId ?: 0) <= 0 || !proxmoxAccount.valid) -> R.string.pve_invalid
    isSpice && !looksLikeSpiceCa(spiceCaPem.orEmpty()) -> R.string.spice_invalid_ca
    else -> null
}

internal suspend fun <T> Connection.connectSpiceTls(
    viewOnly: Boolean,
    routed: Boolean = false,
    connect: suspend (String, UShort, String, String?, Boolean) -> T,
): T {
    require(protocol == ConnectionProtocol.SpiceTls && protocolError() == null)
    require((tunnelId != null) == routed)
    return connect(host, port.toUShort(), vncPassword, spiceCaPem?.trim()?.ifEmpty { null }, viewOnly)
}
