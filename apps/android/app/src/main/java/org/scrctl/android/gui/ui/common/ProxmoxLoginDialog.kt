package org.scrctl.android.gui.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.scrctl.android.gui.R
import org.scrctl.android.gui.session.ProxmoxAccount
import org.scrctl.android.gui.session.ProxmoxSessions
import org.scrctl.android.gui.session.ProxmoxTrust
import org.scrctl.android.gui.session.checkCertificate
import org.scrctl.android.gui.session.proxmoxAuthenticationFailed
import org.scrctl.android.gui.ui.editor.PasswordField
import uniffi.rfb_ffi.NetworkRoute
import org.scrctl.android.gui.session.openRoute
import org.scrctl.android.gui.session.resolveTunnel
import uniffi.rfb_ffi.ProxmoxClient
import uniffi.rfb_ffi.ProxmoxMachine
import uniffi.rfb_ffi.proxmoxCertificate
import uniffi.rfb_ffi.proxmoxLogin

private enum class Step { Probe, Confirm, Password, Loading, Select, Failed }

/** Secrets never enter the instance-state Bundle. Only return credentials after authentication. */
@Composable
internal fun ProxmoxLoginDialog(
    account: ProxmoxAccount,
    onCancel: () -> Unit,
    expired: Boolean = false,
    initialPassword: String = "",
    rememberPassword: Boolean = false,
    onAuthenticated: ((String, String?) -> Unit)? = null,
    onSelect: ((ProxmoxMachine, String?, String) -> Unit)? = null,
) = key(account) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var route by remember { mutableStateOf<NetworkRoute?>(null) }
    var step by remember { mutableStateOf(Step.Probe) }
    var fingerprint by remember { mutableStateOf<String?>(null) }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(if (expired) R.string.pve_expired else null) }
    var saveLogin by remember { mutableStateOf(initialPassword.isNotEmpty()) }
    var autoLoginPending by remember { mutableStateOf(initialPassword.isNotEmpty()) }
    var acceptedPassword by remember { mutableStateOf("") }
    var machines by remember { mutableStateOf(emptyList<ProxmoxMachine>()) }
    var pending by remember { mutableStateOf<ProxmoxClient?>(null) }

    DisposableEffect(Unit) {
        onDispose { pending?.close(); route?.close() }
    }

    LaunchedEffect(Unit) {
        try {
            val path = account.resolveTunnel(context)?.openRoute(context)
            if (!isActive) {
                path?.close()
                return@LaunchedEffect
            }
            route = path
            fingerprint = (if (path == null) proxmoxCertificate(account.host, account.port.toUShort())
                else path.certificate(account.host, account.port.toUShort())).ifEmpty { null }
            step = when (account.checkCertificate(fingerprint, editing = onSelect != null)) {
                ProxmoxTrust.Accepted -> Step.Password
                ProxmoxTrust.Confirm -> Step.Confirm
                ProxmoxTrust.Changed -> {
                    error = R.string.pve_cert_changed
                    Step.Failed
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = R.string.pve_unreachable
            step = Step.Failed
        }
    }

    fun login() {
        if (step != Step.Password || password.isEmpty()) return
        val secret = password
        password = ""
        step = Step.Loading
        error = null
        scope.launch {
            var client: ProxmoxClient? = null
            try {
                val authenticated = if (account.tunnelId != null) {
                    checkNotNull(route).login(account.host, account.port.toUShort(), account.username, secret, fingerprint)
                } else proxmoxLogin(account.host, account.port.toUShort(), account.username, secret, fingerprint)
                client = authenticated
                ensureActive()
                if (onSelect != null) {
                    machines = authenticated.machines().sortedBy { it.vmId }
                    ensureActive()
                    if (machines.isEmpty()) {
                        error = R.string.pve_empty
                        step = Step.Failed
                    } else {
                        acceptedPassword = if (rememberPassword) secret else ""
                        pending = authenticated
                        client = null
                        step = Step.Select
                    }
                } else {
                    ProxmoxSessions.remember(account, authenticated)
                    client = null
                    onAuthenticated?.invoke(if (saveLogin) secret else "", account.tunnelRevision)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = when {
                    failure.proxmoxAuthenticationFailed -> R.string.pve_login_failed
                    client != null -> R.string.pve_list_failed
                    else -> R.string.pve_unreachable
                }
                step = Step.Password
            } finally {
                client?.close()
            }
        }
    }

    // Auto-submit only after checking the exact saved certificate and route.
    LaunchedEffect(step) {
        if (step == Step.Password && autoLoginPending && fingerprint == account.fingerprint) {
            autoLoginPending = false
            password = initialPassword
            login()
        }
    }

    fun select(machine: ProxmoxMachine) {
        val client = pending ?: return
        if (step != Step.Select) return
        step = Step.Loading
        scope.launch {
            ProxmoxSessions.remember(account.copy(fingerprint = fingerprint), client)
            pending = null
            onSelect?.invoke(machine, fingerprint, acceptedPassword)
        }
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = {
            Text(stringResource(when (step) {
                Step.Confirm -> R.string.pve_certificate
                Step.Select -> R.string.pve_save_machine
                else -> R.string.pve_title
            }))
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("${account.host}:${account.port} · ${account.username}")
                error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                when (step) {
                    Step.Probe, Step.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    Step.Confirm -> {
                        val observed = fingerprint
                        if (observed == null) {
                            Text(stringResource(R.string.pve_system_trust))
                        } else {
                            Text(stringResource(R.string.pve_verify))
                            Text(observed, fontFamily = FontFamily.Monospace)
                        }
                    }
                    Step.Password -> {
                        if (onAuthenticated != null) {
                            org.scrctl.android.gui.ui.editor.RememberSecret(saveLogin) { saveLogin = it }
                        }
                        PasswordField(
                            value = password,
                            onValueChange = { password = it },
                            label = stringResource(R.string.pve_password),
                            supportingText = stringResource(if (rememberPassword || saveLogin && onAuthenticated != null)
                                R.string.pve_encrypted else R.string.pve_memory_only),
                        )
                    }
                    Step.Select -> machines.forEach { machine ->
                        TextButton(onClick = { select(machine) }, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(machine.name.ifBlank { "VM ${machine.vmId}" })
                                Text(
                                    stringResource(
                                        if (machine.running) R.string.pve_running else R.string.pve_stopped,
                                        machine.vmId.toInt(),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Step.Failed -> Unit
                }
            }
        },
        confirmButton = {
            when (step) {
                Step.Confirm -> TextButton(onClick = { step = Step.Password }) {
                    Text(stringResource(R.string.pve_trust))
                }
                Step.Password -> TextButton(onClick = { login() }, enabled = password.isNotEmpty()) {
                    Text(stringResource(R.string.pve_login))
                }
                else -> Unit
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}
