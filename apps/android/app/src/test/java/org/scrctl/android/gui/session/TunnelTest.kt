package org.scrctl.android.gui.session

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.ConnectionProtocol
import org.scrctl.android.gui.data.NetworkTunnel
import org.scrctl.android.gui.data.SshCredentials
import org.scrctl.android.gui.data.accepts
import org.scrctl.android.gui.data.putProtocolFields
import org.scrctl.android.gui.data.resolveTunnel
import org.scrctl.android.gui.data.sharedTunnelDraft
import uniffi.rfb_ffi.NetworkCapability

class TunnelTest {
    @Test fun hpRequiresBothTransportsAndKeepsPasswordsSeparate() {
        val hp = ConnectionProtocol.MacHighPerformance
        assertFalse(hp.accepts(listOf(NetworkCapability.TCP_STREAM)))
        assertFalse(hp.accepts(listOf(NetworkCapability.UDP_DATAGRAMS)))
        assertTrue(hp.accepts(NetworkCapability.entries))
        val c = org.scrctl.android.gui.ui.library.parseQuickHp("user@192.168.0.2")!!
        assertTrue(c.isHp)
        val fullWidth = org.scrctl.android.gui.ui.library.parseQuickHp("user＠10.24.24.3")!!
        assertEquals("user", fullWidth.username)
        assertEquals("10.24.24.3", fullWidth.host)
        assertNull(org.scrctl.android.gui.ui.library.parseQuickHp("user＠other@10.0.0.1"))
        assertNull(org.scrctl.android.gui.ui.library.parseQuickHp("user:secret@192.168.0.2"))
        assertNull(org.scrctl.android.gui.ui.library.parseQuickHp("user@203.0.113.5"))
        assertNull(org.scrctl.android.gui.ui.library.parseQuickHp("user@192.168.0.2:22"))
        val item = JSONObject()
        item.putProtocolFields(c.copy(vncPassword = "ignored", hpPassword = "sample", proxmoxPassword = "ignored"))
        assertEquals("sample", item.getString("hpPassword"))
        assertFalse(item.has("vncPassword"))
        assertFalse(item.has("proxmoxPassword"))
        assertFalse(JSONObject().apply { putProtocolFields(c) }.has("hpPassword"))
    }

    private val remote = Connection(name = "Example", host = "desktop.invalid",
        protocol = ConnectionProtocol.SpiceTls, tunnelId = "shared")

    @Test fun protocolChoosesFromInnerCapabilities() {
        for (protocol in listOf(ConnectionProtocol.Vnc, ConnectionProtocol.SpiceTls, ConnectionProtocol.Proxmox)) {
            assertFalse(protocol.accepts(emptyList()))
            assertFalse(protocol.accepts(listOf(NetworkCapability.UDP_DATAGRAMS)))
            assertTrue(protocol.accepts(listOf(NetworkCapability.TCP_STREAM)))
            assertTrue(protocol.accepts(NetworkCapability.entries))
        }
        assertFalse(ConnectionProtocol.Unsupported.accepts(NetworkCapability.entries))
    }

    @Test fun missingAndMixedRoutesFailBeforeDialing() = runBlocking {
        assertTrue(runCatching { remote.resolveTunnel(emptyList()) }.isFailure)
        assertNull(remote.copy(tunnelId = null).resolveTunnel(emptyList()))
        assertNotNull(remote.copy(openVpnConfig = "inline").protocolError())
        var dialed = false
        val result = runCatching { remote.connectSpiceTls(false) { _, _, _, _, _ -> dialed = true } }
        assertTrue(result.isFailure)
        assertFalse(dialed)
    }

    @Test fun encryptedLibraryPayloadRoundTripsAllTunnelKinds() {
        for (tunnel in listOf(
            NetworkTunnel("Home", ssh = SshCredentials(host = "jump.invalid", username = "user")),
            NetworkTunnel("Office", wireGuardConfig = "fixture"),
            NetworkTunnel("Lab", openVpnConfig = "fixture"),
        )) {
            assertEquals(tunnel, NetworkTunnel.decode(JSONObject(tunnel.encode().toString())))
        }
        assertTrue(runCatching { NetworkTunnel("Invalid", openVpnConfig = "a", wireGuardConfig = "b") }.isFailure)
    }

    @Test fun legacySshDefaultHostIsResolvedBeforeSharing() {
        val legacy = remote.copy(protocol = ConnectionProtocol.Vnc, tunnelId = null,
            ssh = SshCredentials(username = "user"))
        assertEquals(legacy.host, legacy.sharedTunnelDraft()?.ssh?.host)
        assertNull(legacy.copy(wireGuardConfig = "ambiguous").sharedTunnelDraft())
    }

    @Test fun pveLoginIsBoundToTheSelectedRouteAndRevision() {
        val pve = remote.copy(protocol = ConnectionProtocol.Proxmox, proxmoxPassword = "fixture", proxmoxVmId = 110)
        val account = pve.proxmoxAccount.copy(tunnelRevision = "revision1")
        assertNotEquals(account, account.copy(tunnelRevision = "revision2"))
        assertNotEquals(account, pve.copy(tunnelId = null).proxmoxAccount)
        val record = JSONObject().apply { putProtocolFields(pve) }
        assertEquals("fixture", record.getString("proxmoxPassword"))
        assertFalse(record.has("vncPassword"))
        assertFalse(JSONObject().apply { putProtocolFields(remote) }.has("proxmoxPassword"))
    }
}
