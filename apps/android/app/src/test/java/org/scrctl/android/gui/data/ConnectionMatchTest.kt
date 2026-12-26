package org.scrctl.android.gui.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionMatchTest {
    @Test fun defaultQualityIsHighAndStoredPresetsArePreserved() {
        assertEquals(QualityPreset.High, Connection(name = "VNC", host = "office.local").quality)
        assertEquals(QualityPreset.High, QualityPreset.fromStored(""))
        assertEquals(QualityPreset.High, QualityPreset.fromStored("unknown"))
        QualityPreset.entries.forEach { assertEquals(it, QualityPreset.fromStored(it.name)) }
    }

    @Test fun newMacMatchesDevice() {
        val hp = Connection(name = "Mac", host = "mac.local", protocol = ConnectionProtocol.MacHighPerformance)
        assertEquals("fit", hp.hpSize)
    }

    @Test fun duplicateKeepsRouteAndClearsCredentials() {
        val source = Connection(name = "Mac", host = "mac.local", username = "alice",
            protocol = ConnectionProtocol.MacHighPerformance, hpSize = "4k",
            hpPassword = "secret", lastConnectedAt = 42L, tunnelId = "vpn", hpTunnelRevision = "v2")
        val copy = source.duplicate("Mac Copy")
        org.junit.Assert.assertNotEquals(source.id, copy.id)
        assertEquals(source.copy(id = copy.id, name = "Mac Copy", hpPassword = "", lastConnectedAt = null), copy)
        assertEquals("secret", source.hpPassword)
        val other = Connection(name = "Host", host = "office.local", vncPassword = "vnc",
            proxmoxPassword = "pve", ssh = SshCredentials(username = "user", password = "ssh"))
        val otherCopy = other.duplicate("Host Copy")
        assertEquals("", otherCopy.vncPassword)
        assertEquals("", otherCopy.proxmoxPassword)
        assertEquals("", otherCopy.ssh?.password)
    }

    @Test fun sourcesDoNotIntroduceExtraEngines() {
        assertEquals(Engine.Vnc, ConnectionProtocol.fromStored("").engine)
        assertEquals(Engine.MacHighPerformance, ConnectionProtocol.MacHighPerformance.engine)
        assertEquals(Engine.Spice, ConnectionProtocol.SpiceTls.engine)
        assertEquals(Engine.Spice, ConnectionProtocol.Proxmox.engine)
        assertEquals(Engine.Xdb, NearbyDevice.Iphone("example", "Phone").engine)
        assertNull(ConnectionProtocol.fromStored("unknown").engine)
    }

    @Test fun nearbyAndQuickConnectReuseSavedEndpointWithItsSettings() {
        val saved = Connection(name = "Office", host = "office.local.", username = "alice", vncPassword = "existing")
        val target = Connection(name = "Discovered", host = "OFFICE.local")
        val library = listOf(saved)
        assertEquals(saved, library.matchingEndpoint(target))
        assertEquals(saved, library.matchingEndpoint(target.copy(username = "alice")))
        assertNull(library.matchingEndpoint(target.copy(username = "bob")))
        assertNull(library.matchingEndpoint(target.copy(port = 5901)))
    }
}
