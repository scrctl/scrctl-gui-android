package org.scrctl.android.gui.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.scrctl.android.gui.ui.library.parseQuickSunshine
import uniffi.rfb_ffi.NetworkCapability

class SunshineTest {
    @Test fun quickConnectUsesGameStreamHttpAndKeepsPasswordsOutOfTheCard() {
        val card = checkNotNull(parseQuickSunshine(" Workstation.LAN "))
        assertEquals("workstation.lan:47989", card.sunshineEndpoint)
        assertEquals(47989, card.port)
        assertEquals("sunshine", card.protocol.storedName)
        assertEquals(ConnectionProtocol.Sunshine, ConnectionProtocol.fromStored("sunshine"))
        assertEquals(Engine.Sunshine, card.protocol.engine)
        assertFalse(card.isHp || card.isSpice || card.sharedClipboard)
        assertEquals(SunshineProfile.FullHd, card.sunshineProfile)
        assertEquals(listOf(1920, 1080, 60, 20_000), card.sunshineProfile.run { listOf(width, height, fps, bitrateKbps) })
        assertEquals(listOf(1280, 720, 30), SunshineProfile.Hd.run { listOf(width, height, fps) })
        assertFalse(card.sunshineHevc)
        assertTrue(card.sunshineAudio)
        val serialized = JSONObject().apply {
            putProtocolFields(card.copy(
                vncPassword = "ignore", hpPassword = "ignore", proxmoxPassword = "ignore",
                sunshineProfile = SunshineProfile.Hd, sunshineAudio = false, sunshineHevc = true,
            ))
        }
        assertEquals(setOf("sunshineProfile", "sunshineHevc", "sunshineAudio"), serialized.keys().asSequence().toSet())
        assertEquals("Hd", serialized.getString("sunshineProfile"))
        assertTrue(serialized.getBoolean("sunshineHevc"))
        assertFalse(serialized.getBoolean("sunshineAudio"))
    }

    @Test fun explicitPortsAndIpv6AreUnambiguous() {
        assertEquals("game.local:48000", parseQuickSunshine("game.local:48000")?.sunshineEndpoint)
        assertEquals("[2001:db8::1]:47989", parseQuickSunshine("2001:DB8::1")?.sunshineEndpoint)
        assertEquals("[2001:db8::1]:48000", parseQuickSunshine("[2001:db8::1]:48000")?.sunshineEndpoint)
        assertEquals("[::1]:65535", sunshineAddress("[::1]", 65535))
        assertNull(sunshineAddress("game.local:47989", 47989))
        for (address in listOf("", ":48000", "host:", "user@host", "user:secret@host", "http://host",
            "host/path", "host?app=2", "host#pin", "host:65536", "host:0", "host:-1", "host:abc",
            "host name", "[::1]:0", "bad..name", "name\n.other", "a".repeat(64) + ".local")) {
            assertNull(address, parseQuickSunshine(address))
        }
    }

    @Test fun tunnelSelectionNeverFallsBackToDirect() {
        val card = checkNotNull(parseQuickSunshine("192.168.1.20"))
        assertFalse(card.protocol.accepts(NetworkCapability.entries))
        assertTrue(card.sameEndpoint(card.copy(id = "another-card")))
        assertFalse(card.sameEndpoint(card.copy(protocol = ConnectionProtocol.Vnc)))
        assertNotEquals(card.sunshineEndpoint, card.copy(port = 47990).sunshineEndpoint)
        assertFalse(card.sameEndpoint(card.copy(host = "192.168.1.21")))
        for (routed in listOf(
            card.copy(tunnelId = "missing"), card.copy(ssh = SshCredentials(username = "user")),
            card.copy(openVpnConfig = "vpn"), card.copy(wireGuardConfig = "wg"),
        )) {
            assertNull(routed.sunshineEndpoint)
            assertFalse(routed.sameEndpoint(card))
            assertNull(listOf(routed).matchingEndpoint(card))
        }
    }

    @Test fun appIdsDetermineLaunchAndResumeEvenWithDuplicateTitles() {
        val apps = listOf(SunshineApp(9u, "Game"), SunshineApp(5u, "Game"), SunshineApp(0u, "Invalid"))
        val idle = SunshineApps(0u, apps + apps)
        assertEquals(listOf(9u, 5u), idle.choices.map { it.id })
        assertFalse(idle.selectable(0u))
        assertFalse(idle.selectable(7u))
        assertTrue(idle.selectable(9u))
        val running = SunshineApps(5u, apps)
        assertEquals(5u, running.choices.first().id)
        assertTrue(running.selectable(5u))
        assertFalse(running.selectable(9u))
    }

    @Test fun missingRunningAppIsOfferedByIdAndNeverSwitched() {
        val active = SunshineApps(UInt.MAX_VALUE, listOf(SunshineApp(4u, "Desktop")))
        assertEquals(SunshineApp(UInt.MAX_VALUE, ""), active.choices.first())
        assertTrue(active.selectable(UInt.MAX_VALUE))
        assertFalse(active.selectable(4u))
        assertTrue(SunshineApps(0u, emptyList()).choices.isEmpty())
    }
}
