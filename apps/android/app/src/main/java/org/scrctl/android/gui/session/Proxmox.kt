package org.scrctl.android.gui.session

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.scrctl.android.gui.data.Connection
import uniffi.rfb_ffi.ProxmoxClient
import uniffi.rfb_ffi.SessionFailure
import uniffi.rfb_ffi.SessionFailureKind
import uniffi.rfb_ffi.SpiceViewerFile

internal fun qualifiedProxmoxUser(input: String): String {
    val user = input.trim()
    return if (user.isEmpty() || '@' in user) user else "$user@pam"
}

/** Neither a host alias nor another realm may reuse a login or certificate decision. */
internal data class ProxmoxAccount(
    val host: String,
    val port: Int,
    val username: String,
    val fingerprint: String? = null,
    val tunnelId: String? = null,
    val tunnelRevision: String? = null,
) {
    val valid: Boolean
        get() = host.isNotBlank() && !host.any { it.isWhitespace() || it in "/?#@" } &&
            port in 1..65535 && username.indexOf('@') > 0 && !username.endsWith('@') &&
            !username.any(Char::isWhitespace)
}

internal enum class ProxmoxTrust { Accepted, Confirm, Changed }

internal fun ProxmoxAccount.checkCertificate(observed: String?, editing: Boolean): ProxmoxTrust = when {
    fingerprint == observed -> ProxmoxTrust.Accepted
    !editing -> ProxmoxTrust.Changed
    else -> ProxmoxTrust.Confirm
}

internal val Connection.proxmoxAccount: ProxmoxAccount
    get() = ProxmoxAccount(host, port, username, proxmoxFingerprint, tunnelId)

internal val Exception.proxmoxAuthenticationFailed: Boolean
    get() = this is SessionFailure.Session && kind == SessionFailureKind.AUTHENTICATION_FAILED

internal class ProxmoxLoginRequired(val expired: Boolean) : Exception()

/**
 * Process-only logins shared by the library and detached session windows. Serialize
 * replacement with console requests to avoid closing a UniFFI handle in use.
 */
internal object ProxmoxSessions {
    private val lock = Mutex()
    private val clients = LinkedHashMap<ProxmoxAccount, ProxmoxClient>(8, 0.75f, true)

    suspend fun remember(account: ProxmoxAccount, client: ProxmoxClient) = lock.withLock {
        clients.put(account, client)?.close()
        if (clients.size > 8) clients.remove(clients.keys.first())?.close()
    }

    suspend fun open(connection: Connection, tunnelRevision: String? = null, closed: () -> Boolean = { false }): SpiceViewerFile = lock.withLock {
        // A detached window may have been closed while another held the login lock.
        currentCoroutineContext().ensureActive()
        if (closed()) throw CancellationException("Session closed")
        val account = connection.proxmoxAccount.copy(tunnelRevision = tunnelRevision)
        require((account.tunnelId == null) == (tunnelRevision == null))
        val client = clients[account] ?: throw ProxmoxLoginRequired(expired = false)
        try {
            client.openConsole(checkNotNull(connection.proxmoxVmId).toUInt())
        } catch (error: SessionFailure.Session) {
            if (!error.proxmoxAuthenticationFailed) {
                if (account.tunnelId != null) clients.remove(account)?.close()
                throw error
            }
            clients.remove(account)?.close()
            throw ProxmoxLoginRequired(expired = true)
        }
    }
}

/** Only a rejected SPICE handshake can renew a ticket. API failures belong to login recovery. */
internal suspend fun <T> connectProxmoxConsole(
    closed: () -> Boolean,
    request: suspend () -> SpiceViewerFile?,
    connect: suspend (SpiceViewerFile) -> T,
): T? {
    var renewed = false
    while (!closed()) {
        currentCoroutineContext().ensureActive()
        val console = request() ?: return null
        try {
            if (closed()) return null
            currentCoroutineContext().ensureActive()
            return connect(console)
        } catch (error: SessionFailure.Session) {
            if (renewed || !error.proxmoxAuthenticationFailed) throw error
            renewed = true
        } finally {
            console.close()
        }
    }
    return null
}
