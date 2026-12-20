package org.scrctl.android.gui.session

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.ConnectionProtocol
import org.scrctl.android.gui.data.matchingEndpoint
import org.scrctl.android.gui.data.putProtocolFields
import org.scrctl.android.gui.ui.session.SessionLogin
import uniffi.rfb_ffi.NoHandle
import uniffi.rfb_ffi.ProxmoxClient
import uniffi.rfb_ffi.SessionFailure
import uniffi.rfb_ffi.SessionFailureKind
import uniffi.rfb_ffi.SpiceViewerFile

class ProxmoxTest {
    private val vm = Connection(
        name = "Desktop", host = "pve.invalid", port = Connection.DEFAULT_PROXMOX_PORT,
        username = "viewer@pam", protocol = ConnectionProtocol.Proxmox,
        proxmoxVmId = 110, proxmoxFingerprint = "AA:BB",
    )

    @Test fun acceptedPveSecretStaysSeparateFromSpiceTicketAndCanBeForgotten() {
        val login = SessionLogin(vm)
        login.failed(CredentialChallenge.Rejected)
        login.proxmoxAuthenticated("fixture")
        assertEquals("fixture", login.attempt.proxmoxPassword)
        assertEquals("", login.attempt.vncPassword)
        assertNull(login.accepted())
        login.failed(CredentialChallenge.Rejected)
        login.proxmoxAuthenticated("")
        assertEquals("", login.attempt.proxmoxPassword)
        assertEquals(2, login.generation)
    }

    @Test fun editorDefaultsToPamAndPreservesExplicitRealms() {
        assertEquals("root@pam", qualifiedProxmoxUser(" root "))
        assertEquals("user@pve", qualifiedProxmoxUser("user@pve"))
        assertEquals("user@custom", qualifiedProxmoxUser("user@custom"))
        assertEquals("", qualifiedProxmoxUser(" "))
        assertEquals("user@", qualifiedProxmoxUser("user@"))
    }

    @Test fun savedCardKeepsOnlyTheMachineAndTrustDecisionAsProtocolFields() {
        val record = JSONObject()
        record.putProtocolFields(vm.copy(vncPassword = "not-for-pve", spiceCaPem = "not-for-pve"))
        assertEquals(2, record.length())
        assertEquals(110, record.getInt("proxmoxVmId"))
        assertEquals("AA:BB", record.getString("proxmoxFingerprint"))
        assertEquals(ConnectionProtocol.Proxmox, ConnectionProtocol.fromStored("Proxmox"))
        assertEquals(8006, vm.port)
        assertTrue(vm.isSpice)
        assertNull(vm.protocolError())
    }

    @Test fun loginCanBeSharedByVmsButNeverByOtherOriginsAccountsOrPins() {
        val otherVm = vm.copy(proxmoxVmId = 111)
        assertEquals(vm.proxmoxAccount, otherVm.proxmoxAccount)
        assertNull(listOf(vm).matchingEndpoint(otherVm))
        for (other in listOf(
            vm.copy(host = "another.invalid"), vm.copy(port = 8007),
            vm.copy(username = "viewer@pve"), vm.copy(proxmoxFingerprint = null),
            vm.copy(proxmoxFingerprint = "AB:CD"),
        )) {
            assertNotEquals(vm.proxmoxAccount, other.proxmoxAccount)
            assertNull(listOf(vm).matchingEndpoint(other))
        }
        assertNull(listOf(vm).matchingEndpoint(vm.copy(protocol = ConnectionProtocol.SpiceTls)))
        assertNull(listOf(vm).matchingEndpoint(vm.copy(protocol = ConnectionProtocol.Vnc)))
    }

    @Test fun aChangedCertificateRequiresEditingTheSavedCard() {
        val pinned = vm.proxmoxAccount
        val system = pinned.copy(fingerprint = null)
        assertEquals(ProxmoxTrust.Accepted, system.checkCertificate(null, editing = false))
        assertEquals(ProxmoxTrust.Accepted, pinned.checkCertificate("AA:BB", editing = false))
        assertEquals(ProxmoxTrust.Changed, pinned.checkCertificate(null, editing = false))
        assertEquals(ProxmoxTrust.Confirm, pinned.checkCertificate(null, editing = true))
        assertEquals(ProxmoxTrust.Changed, pinned.checkCertificate("CC:DD", editing = false))
        assertEquals(ProxmoxTrust.Changed, system.checkCertificate("CC:DD", editing = false))
        assertEquals(ProxmoxTrust.Confirm, system.checkCertificate("CC:DD", editing = true))
        assertEquals(ProxmoxTrust.Confirm, pinned.checkCertificate("CC:DD", editing = true))
    }

    @Test fun reconnectRequestsANewConsoleAndOnlyAuthenticationFailureEvictsTheClient() = runBlocking {
        val card = vm.copy(host = "reconnect.invalid")
        val requests = mutableListOf<UInt>()
        var failure: SessionFailureKind? = null
        val client = object : ProxmoxClient(NoHandle) {
            override suspend fun openConsole(vmId: UInt): SpiceViewerFile {
                requests += vmId
                failure?.let { throw SessionFailure.Session(it, "fixture") }
                return SpiceViewerFile(NoHandle)
            }
        }
        ProxmoxSessions.remember(card.proxmoxAccount, client)
        ProxmoxSessions.open(card).close()
        ProxmoxSessions.open(card).close()
        assertTrue(runCatching { ProxmoxSessions.open(card.copy(port = 9000)) }.exceptionOrNull() is ProxmoxLoginRequired)
        failure = SessionFailureKind.NETWORK
        assertTrue(runCatching { ProxmoxSessions.open(card) }.exceptionOrNull() is SessionFailure.Session)
        failure = SessionFailureKind.AUTHENTICATION_FAILED
        val expired = runCatching { ProxmoxSessions.open(card) }.exceptionOrNull()
        assertTrue(expired is ProxmoxLoginRequired && expired.expired)
        assertTrue(client.uniffiIsDestroyed)
        val missing = runCatching { ProxmoxSessions.open(card) }.exceptionOrNull()
        assertTrue(missing is ProxmoxLoginRequired && !missing.expired)
        assertEquals(List(4) { 110u }, requests)
    }

    @Test fun rejectedHandshakeGetsOneFreshTicketAndClosesBothHandles() = runBlocking {
        val tickets = mutableListOf<SpiceViewerFile>()
        val result = connectProxmoxConsole({ false }, {
            assertTrue(tickets.all { it.uniffiIsDestroyed })
            SpiceViewerFile(NoHandle).also { tickets += it }
        }) {
            if (tickets.size == 1) throw SessionFailure.Session(SessionFailureKind.AUTHENTICATION_FAILED, "expired")
            "connected"
        }
        assertEquals("connected", result)
        assertEquals(2, tickets.size)
        assertTrue(tickets.all { it.uniffiIsDestroyed })
    }

    @Test fun onlyAuthenticationFailureRenewsAndNeverMoreThanOnce() = runBlocking {
        for (kind in listOf(
            SessionFailureKind.AUTHENTICATION_FAILED, SessionFailureKind.NETWORK,
            SessionFailureKind.PROTOCOL, SessionFailureKind.CONNECTION_REFUSED,
        )) {
            var requests = 0
            val failure = SessionFailure.Session(kind, "fixture")
            val caught = runCatching {
                connectProxmoxConsole<Unit>({ false }, {
                    check(++requests <= 2)
                    SpiceViewerFile(NoHandle)
                }) { throw failure }
            }.exceptionOrNull()
            assertSame(failure, caught)
            assertEquals(if (kind == SessionFailureKind.AUTHENTICATION_FAILED) 2 else 1, requests)
        }
    }

    @Test fun closeAndApiLoginChallengesDoNotRetryTheHandshake() = runBlocking {
        var closed = false
        var requests = 0
        val result = connectProxmoxConsole<Unit>({ closed }, {
            requests++
            SpiceViewerFile(NoHandle)
        }) {
            closed = true
            throw SessionFailure.Session(SessionFailureKind.AUTHENTICATION_FAILED, "cancelled")
        }
        assertNull(result)
        assertEquals(1, requests)
        val login = ProxmoxLoginRequired(expired = true)
        val caught = runCatching {
            connectProxmoxConsole<Unit>({ false }, {
                requests++
                throw login
            }) { fail("No console was issued") }
        }.exceptionOrNull()
        assertSame(login, caught)
        assertEquals(2, requests)
    }

    @Test fun noDirectSpiceFallbackOrCredentialStorageOnRetry() = runBlocking {
        assertEquals(R.string.pve_invalid, vm.copy(username = "viewer").protocolError())
        assertEquals(R.string.pve_invalid, vm.copy(proxmoxVmId = null).protocolError())
        assertEquals(R.string.spice_tunnel_unsupported, vm.copy(openVpnConfig = "vpn").protocolError())
        assertTrue(runCatching {
            vm.connectSpiceTls(false) { _, _, _, _, _ -> error("Unexpected direct connection") }
        }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { ProxmoxSessions.open(vm) }.exceptionOrNull() is ProxmoxLoginRequired)
        val login = SessionLogin(vm)
        login.failed(CredentialChallenge.Rejected)
        login.retry("viewer@pam", "not-for-vnc", true)
        assertEquals(0, login.generation)
        login.proxmoxAuthenticated()
        assertEquals(1, login.generation)
        assertNull(login.challenge)
        assertEquals("", login.attempt.vncPassword)
        assertNull(login.accepted())
    }
}
