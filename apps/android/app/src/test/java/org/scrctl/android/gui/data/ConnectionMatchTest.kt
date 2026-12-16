package org.scrctl.android.gui.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionMatchTest {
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
