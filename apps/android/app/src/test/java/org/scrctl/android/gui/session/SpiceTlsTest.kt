package org.scrctl.android.gui.session

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.ConnectionProtocol
import org.scrctl.android.gui.data.SshCredentials
import org.scrctl.android.gui.data.matchingEndpoint

class SpiceTlsTest {
    private val profile = Connection(
        name = "Desktop", host = "desktop.invalid", port = 6123,
        protocol = ConnectionProtocol.SpiceTls,
    )

    @Test fun legacyAndQuickConnectionsNeverReuseASpiceTicket() {
        val legacy = Connection(name = "Old", host = profile.host, port = profile.port)
        assertEquals(ConnectionProtocol.Vnc, legacy.protocol)
        assertEquals(ConnectionProtocol.Vnc, ConnectionProtocol.fromStored(""))
        assertEquals(profile.protocol, ConnectionProtocol.fromStored(profile.protocol.name))
        val saved = profile.copy(vncPassword = "test-ticket")
        assertNull(listOf(saved).matchingEndpoint(legacy))
        assertEquals(legacy, listOf(saved, legacy).matchingEndpoint(legacy))
        assertEquals(R.string.protocol_unsupported, legacy.copy(protocol = ConnectionProtocol.fromStored("unknown")).protocolError())
    }

    @Test fun passesTheTlsPortAndViewOnlyFlagWithOptionalTicketAndCa() = runBlocking {
        val result = profile.copy(spiceCaPem = "  ").connectSpiceTls(true) { host, port, ticket, ca, readOnly ->
            assertEquals(profile.host, host)
            assertEquals(6123, port.toInt())
            assertEquals("", ticket)
            assertNull(ca)
            assertTrue(readOnly)
            "connected"
        }
        assertEquals("connected", result)
    }

    @Test fun passesNonblankPemToCoreForCertificateValidationWithoutAlteringTicket() = runBlocking {
        val pem = "-----BEGIN CERTIFICATE-----\nfixture\n-----END CERTIFICATE-----"
        val configured = profile.copy(spiceCaPem = " $pem\n", vncPassword = " ticket ")
        configured.connectSpiceTls(false) { _, _, ticket, ca, readOnly ->
            assertEquals(" ticket ", ticket)
            assertEquals(pem, ca)
            assertEquals(false, readOnly)
        }
    }

    @Test fun neverFallsBackToDirectTlsWhenATunnelIsConfigured() = runBlocking {
        for (tunneled in listOf(
            profile.copy(ssh = SshCredentials(username = "test")),
            profile.copy(wireGuardConfig = "wireguard"),
            profile.copy(openVpnConfig = "openvpn"),
        )) {
            assertEquals(R.string.spice_tunnel_unsupported, tunneled.protocolError())
            assertNull(tunneled.copy(protocol = ConnectionProtocol.Vnc).protocolError())
            val failure = runCatching {
                tunneled.connectSpiceTls(false) { _, _, _, _, _ -> error("Unexpected direct connection") }
            }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
        }
    }

    @Test fun rejectsInvalidPortAndMalformedCaBeforeDialing() {
        for (port in listOf(-1, 0, 65536)) {
            assertEquals(R.string.editor_error_port, profile.copy(port = port).protocolError())
        }
        for (pem in listOf("garbage", "-----BEGIN PRIVATE KEY-----\nfixture\n-----END PRIVATE KEY-----")) {
            assertEquals(R.string.spice_invalid_ca, profile.copy(spiceCaPem = pem).protocolError())
        }
    }
}
