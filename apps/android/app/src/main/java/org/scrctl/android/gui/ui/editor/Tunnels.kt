package org.scrctl.android.gui.ui.editor

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.ConnectionProtocol
import org.scrctl.android.gui.data.SshAuthMode
import org.scrctl.android.gui.data.SshCredentials
import org.scrctl.android.gui.data.SshKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.rfb_ffi.validateOpenvpnProfile

import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.collectAsState
import org.scrctl.android.gui.data.ConnectionStore
import org.scrctl.android.gui.data.NetworkTunnel
import org.scrctl.android.gui.data.sharedTunnelDraft
import org.scrctl.android.gui.data.accepts
import org.scrctl.android.gui.data.label
import uniffi.rfb_ffi.NetworkTunnelKind

@Composable
internal fun TunnelPicker(
    protocol: ConnectionProtocol, tunnels: List<NetworkTunnel>, selectedId: String?, keepInline: Boolean,
    seed: Connection?, keys: List<SshKey>, onSelect: (String?, Boolean) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var legacy by remember { mutableStateOf<NetworkTunnel?>(null) }
    val kinds = remember(protocol) { NetworkTunnelKind.entries.filter { protocol.accepts(it) } }
    val selected = tunnels.singleOrNull { it.id == selectedId }
    Box {
        val label = when {
            selected != null -> selected.name + " · " + selected.kind.label
            selectedId != null -> stringResource(R.string.tunnel_missing)
            keepInline -> stringResource(R.string.tunnel_legacy)
            else -> stringResource(R.string.tunnel_direct)
        }
        if (kinds.isEmpty() && selectedId == null && !keepInline) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.editor_tunnel), Modifier.weight(1f))
                Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else ChoiceAnchor(stringResource(R.string.editor_tunnel), label) { expanded = true }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.tunnel_direct)) },
                onClick = { expanded = false; onSelect(null, false) })
            if (seed?.hasInlineTunnel == true && protocol == ConnectionProtocol.Vnc) {
                DropdownMenuItem(text = { Text(stringResource(R.string.tunnel_legacy)) },
                    onClick = { expanded = false; onSelect(null, true) })
            }
            tunnels.forEach { tunnel ->
                DropdownMenuItem(text = { Text(tunnel.name + " · " + tunnel.kind.label) },
                    enabled = tunnel.kind in kinds, onClick = { expanded = false; onSelect(tunnel.id, false) })
            }
            DropdownMenuItem(text = { Text(stringResource(R.string.tunnel_create)) }, enabled = kinds.isNotEmpty(),
                onClick = { expanded = false; legacy = null; creating = true })
        }
    }
    if (keepInline && seed != null) {
        val draft = remember(seed) { seed.sharedTunnelDraft() }
        if (draft != null && draft.kind in kinds) {
            TextButton(onClick = { legacy = draft; creating = true }) { Text(stringResource(R.string.tunnel_convert)) }
        }
    }
    if (creating) TunnelEditor(legacy, keys, kinds, onDismiss = { creating = false }) {
        creating = false
        onSelect(it.id, false)
    }
}

@Composable
internal fun TunnelManager(keys: List<SshKey>, onDismiss: () -> Unit) {
    val library = ConnectionStore.shared(LocalContext.current)
    val tunnels by library.tunnels.collectAsState()
    val connections by library.connections.collectAsState()
    var editing by remember { mutableStateOf<NetworkTunnel?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<NetworkTunnel?>(null) }
    var failed by remember { mutableStateOf(false) }
    if (creating || editing != null) {
        val close = { creating = false; editing = null }
        TunnelEditor(editing, keys, NetworkTunnelKind.entries, close) { close() }
        return
    }
    deleting?.let { tunnel ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(tunnel.name) },
            text = { Text(stringResource(R.string.tunnel_delete_confirm)) },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.editor_cancel)) } },
            confirmButton = {
                TextButton(onClick = { failed = !library.deleteTunnel(tunnel); deleting = null }) {
                    Text(stringResource(R.string.library_delete_group_action))
                }
            })
        return
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.tunnels)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (failed) Text(stringResource(R.string.tunnel_failed), color = MaterialTheme.colorScheme.error)
                if (tunnels.isEmpty()) Text(stringResource(R.string.tunnel_empty))
                tunnels.forEach { tunnel ->
                    val users = connections.filter { it.tunnelId == tunnel.id }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(modifier = Modifier.weight(1f), onClick = { editing = tunnel }) {
                            Text(tunnel.name + " · " + tunnel.kind.label)
                        }
                        TextButton(enabled = users.isEmpty(), onClick = { deleting = tunnel }) {
                            Text(stringResource(R.string.library_delete_group_action))
                        }
                    }
                    if (users.isNotEmpty()) Text(users.joinToString { it.name }, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = { creating = true }) { Text(stringResource(R.string.tunnel_create)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) } })
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun TunnelEditor(
    seed: NetworkTunnel?, sshKeys: List<SshKey>, kinds: List<NetworkTunnelKind>,
    onDismiss: () -> Unit, onSaved: (NetworkTunnel) -> Unit,
) {
    var name by remember { mutableStateOf(seed?.name.orEmpty()) }
    var kind by remember { mutableStateOf(seed?.kind ?: kinds.first()) }
    val sshEnabled = kind == NetworkTunnelKind.SSH
    var validate by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var sshHost by remember {
        mutableStateOf(seed?.ssh?.host.orEmpty())
    }
    var sshUsername by remember {
        mutableStateOf(seed?.ssh?.username.orEmpty())
    }
    var sshPassword by remember {
        mutableStateOf(seed?.ssh?.password.orEmpty())
    }
    var sshPort by remember {
        mutableStateOf((seed?.ssh?.port ?: SshCredentials.DEFAULT_SSH_PORT).toString())
    }
    var sshFingerprint by remember {
        mutableStateOf(seed?.ssh?.hostKeyFingerprint.orEmpty())
    }
    var sshAuthMode by remember {
        mutableStateOf(seed?.ssh?.authMode ?: SshAuthMode.Password)
    }
    var sshKeyId by remember {
        mutableStateOf(seed?.ssh?.keyId.orEmpty())
    }
    var wireGuardConfig by remember {
        mutableStateOf<String?>(seed?.wireGuardConfig)
    }
    var wireGuardFileName by remember {
        mutableStateOf<String?>(null)
    }
    var wireGuardImportFailed by remember { mutableStateOf(false) }
    var openVpnConfig by remember {
        mutableStateOf<String?>(seed?.openVpnConfig)
    }
    var openVpnFileName by remember {
        mutableStateOf<String?>(null)
    }
    var openVpnSummary by remember { mutableStateOf<String?>(null) }
    var openVpnImportError by remember { mutableStateOf<String?>(null) }
    var keyMenuExpanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wireGuardPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) { readWireGuardConfig(context, uri) }
            if (text == null) {
                wireGuardImportFailed = true
            } else {
                wireGuardConfig = text
                wireGuardFileName = uri.lastPathSegment
                    ?.substringAfterLast('/')
                    ?.take(64)
                    ?.takeIf { it.isNotBlank() }
                wireGuardImportFailed = false
            }
        }
    }

    val openVpnPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) { readOpenVpnConfig(context, uri) }
            if (text == null) {
                openVpnImportError = context.getString(R.string.editor_openvpn_import_failed)
                return@launch
            }
            val result = withContext(Dispatchers.IO) { runCatching { validateOpenvpnProfile(text) } }
            result.fold(
                onSuccess = {
                    openVpnConfig = text
                    openVpnFileName = uri.lastPathSegment
                        ?.substringAfterLast('/')
                        ?.take(64)
                        ?.takeIf { it.isNotBlank() }
                    openVpnImportError = null
                },
                onFailure = { error ->
                    openVpnImportError = error.message
                        ?.takeIf { it.isNotBlank() }
                        ?: context.getString(R.string.editor_openvpn_import_failed)
                },
            )
        }
    }

    LaunchedEffect(openVpnConfig) {
        openVpnSummary = null
        val text = openVpnConfig
        if (text.isNullOrBlank()) return@LaunchedEffect
        openVpnSummary = withContext(Dispatchers.IO) {
            runCatching { validateOpenvpnProfile(text) }.getOrNull()?.let { summary ->
                buildList {
                    add(summary.remote)
                    add(summary.proto)
                    add(summary.cipher)
                    summary.tlsWrap?.let(::add)
                }.joinToString(" · ")
            }
        }
    }

    val sshUsernameError = if (sshEnabled && sshUsername.isBlank()) {
        R.string.editor_error_required
    } else {
        null
    }
    val sshPortNumber = sshPort.toIntOrNull()
    val sshPortError = if (sshEnabled && (sshPortNumber == null || sshPortNumber !in 1..65535)) {
        R.string.editor_error_port
    } else {
        null
    }
    val selectedSshKey = sshKeys.firstOrNull { it.id == sshKeyId }
    val sshKeyError = if (sshEnabled && sshAuthMode == SshAuthMode.PrivateKey && selectedSshKey == null) {
        R.string.editor_ssh_key_required
    } else {
        null
    }

    fun save() {
        validate = true
        if (name.isBlank() || (sshEnabled && sshHost.isBlank()) ||
            sshUsernameError != null || sshPortError != null || sshKeyError != null ||
            (kind == NetworkTunnelKind.WIRE_GUARD && wireGuardConfig.isNullOrBlank()) ||
            (kind == NetworkTunnelKind.OPEN_VPN && openVpnConfig.isNullOrBlank())) return
        val ssh = if (sshEnabled) {
            SshCredentials(
                host = sshHost.trim(),
                username = sshUsername.trim(),
                password = if (sshAuthMode == SshAuthMode.Password) sshPassword else "",
                port = sshPortNumber ?: SshCredentials.DEFAULT_SSH_PORT,
                hostKeyFingerprint = sshFingerprint.trim(),
                authMode = sshAuthMode,
                keyId = if (sshAuthMode == SshAuthMode.PrivateKey) sshKeyId else "",
            )
        } else {
            null
        }
        val tunnel = NetworkTunnel(
            name = name.trim(), id = seed?.id ?: java.util.UUID.randomUUID().toString(), ssh = ssh,
            wireGuardConfig = wireGuardConfig.takeIf { kind == NetworkTunnelKind.WIRE_GUARD },
            openVpnConfig = openVpnConfig.takeIf { kind == NetworkTunnelKind.OPEN_VPN },
        )
        val store = ConnectionStore.shared(context)
        if (store.saveTunnel(tunnel)) {
            ssh?.let { store.rememberUsername(ConnectionProtocol.Vnc, it.username) }
            onSaved(tunnel)
        } else failed = true
    }

    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.tunnels)) },
        confirmButton = { TextButton(onClick = ::save) { Text(stringResource(R.string.editor_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.editor_cancel)) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true,
                    label = { Text(stringResource(R.string.editor_name)) }, isError = validate && name.isBlank())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    kinds.forEach { option ->
                        FilterChip(selected = option == kind, onClick = { kind = option }, label = { Text(option.label) })
                    }
                }
                if (failed) Text(stringResource(R.string.tunnel_failed), color = MaterialTheme.colorScheme.error)
                if (validate && ((sshEnabled && sshHost.isBlank()) ||
                    (kind == NetworkTunnelKind.WIRE_GUARD && wireGuardConfig.isNullOrBlank()) ||
                    (kind == NetworkTunnelKind.OPEN_VPN && openVpnConfig.isNullOrBlank()))) {
                    Text(stringResource(R.string.editor_error_required), color = MaterialTheme.colorScheme.error)
                }
                AnimatedVisibility(visible = sshEnabled) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = sshHost,
                            onValueChange = { if (sshHost != it) sshPassword = ""; sshHost = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.editor_ssh_host)) },
                            singleLine = true,
                            supportingText = {
                                Text(stringResource(R.string.tunnel_host_help))
                            },
                            keyboardOptions = KeyboardOptions(
                                autoCorrectEnabled = false,
                                imeAction = ImeAction.Next,
                            ),
                        )
                        OutlinedTextField(
                            value = sshUsername,
                            trailingIcon = { UsernameMenu(ConnectionProtocol.Vnc, sshUsername, sshHost) { if (sshUsername != it) sshPassword = ""; sshUsername = it } },
                            onValueChange = { if (sshUsername != it) sshPassword = ""; sshUsername = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.editor_ssh_username)) },
                            singleLine = true,
                            isError = validate && sshUsernameError != null,
                            supportingText = if (validate && sshUsernameError != null) {
                                { Text(stringResource(sshUsernameError)) }
                            } else {
                                null
                            },
                            keyboardOptions = KeyboardOptions(
                                autoCorrectEnabled = false,
                                imeAction = ImeAction.Next,
                            ),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = sshAuthMode == SshAuthMode.Password,
                                onClick = { sshAuthMode = SshAuthMode.Password },
                                label = { Text(stringResource(R.string.editor_ssh_auth_password)) },
                            )
                            FilterChip(
                                selected = sshAuthMode == SshAuthMode.PrivateKey,
                                onClick = { sshAuthMode = SshAuthMode.PrivateKey },
                                label = { Text(stringResource(R.string.editor_ssh_auth_key)) },
                            )
                        }
                        if (sshAuthMode == SshAuthMode.Password) {
                            PasswordField(
                                value = sshPassword,
                                onValueChange = { sshPassword = it },
                                label = stringResource(R.string.editor_ssh_password),
                                supportingText = stringResource(R.string.editor_ssh_password_optional),
                            )
                        } else {
                            Box {
                                OutlinedButton(
                                    onClick = { keyMenuExpanded = true },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(selectedSshKey?.name ?: stringResource(R.string.editor_ssh_select_key))
                                }
                                DropdownMenu(
                                    expanded = keyMenuExpanded,
                                    onDismissRequest = { keyMenuExpanded = false },
                                ) {
                                    sshKeys.forEach { key ->
                                        DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Text(key.name)
                                                    Text(
                                                        text = key.fingerprint,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            },
                                            onClick = {
                                                sshKeyId = key.id
                                                keyMenuExpanded = false
                                            },
                                        )
                                    }
                                }
                            }
                            Text(
                                text = stringResource(
                                    if (sshKeys.isEmpty()) {
                                        R.string.editor_ssh_no_keys
                                    } else {
                                        R.string.editor_ssh_manage_keys
                                    },
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (validate && sshKeyError != null) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                        OutlinedTextField(
                            value = sshPort,
                            onValueChange = {
                                val next = it.filter(Char::isDigit)
                                if (sshPort != next) sshPassword = ""
                                sshPort = next
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.editor_ssh_port)) },
                            singleLine = true,
                            isError = validate && sshPortError != null,
                            supportingText = if (validate && sshPortError != null) {
                                { Text(stringResource(sshPortError)) }
                            } else {
                                null
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Next,
                            ),
                        )
                        OutlinedTextField(
                            value = sshFingerprint,
                            onValueChange = { sshFingerprint = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.editor_ssh_fingerprint)) },
                            singleLine = true,
                            supportingText = {
                                Text(stringResource(R.string.editor_ssh_fingerprint_help))
                            },
                            keyboardOptions = KeyboardOptions(
                                autoCorrectEnabled = false,
                                imeAction = ImeAction.Done,
                            ),
                        )
                    }
                }
                if (kind == NetworkTunnelKind.WIRE_GUARD) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.editor_wireguard_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(R.string.editor_wireguard_description),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val selectedWireGuard = wireGuardConfig
                        if (selectedWireGuard.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = {
                                    wireGuardImportFailed = false
                                    wireGuardPicker.launch(arrayOf("*/*"))
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.editor_wireguard_import))
                            }
                        } else {
                            val preview = wireGuardPreview(selectedWireGuard)
                            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(top = 4.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = wireGuardFileName
                                                ?: stringResource(R.string.editor_wireguard_loaded),
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (preview.isNotBlank()) {
                                            Text(
                                                text = preview,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 4,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    TextButton(
                                        onClick = {
                                            wireGuardConfig = null
                                            wireGuardFileName = null
                                            wireGuardImportFailed = false
                                        },
                                    ) {
                                        Text(stringResource(R.string.editor_wireguard_remove))
                                    }
                                }
                            }
                        }
                        if (wireGuardImportFailed) {
                            Text(
                                text = stringResource(R.string.editor_wireguard_import_failed),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
                if (kind == NetworkTunnelKind.OPEN_VPN) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.editor_openvpn_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(R.string.editor_openvpn_description),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val selectedOpenVpn = openVpnConfig
                        if (selectedOpenVpn.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = {
                                    openVpnImportError = null
                                    openVpnPicker.launch(arrayOf("*/*"))
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.editor_openvpn_import))
                            }
                        } else {
                            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(top = 4.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = openVpnFileName
                                                ?: stringResource(R.string.editor_openvpn_loaded),
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val summary = openVpnSummary
                                        if (!summary.isNullOrBlank()) {
                                            Text(
                                                text = summary,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    TextButton(
                                        onClick = {
                                            openVpnConfig = null
                                            openVpnFileName = null
                                            openVpnSummary = null
                                            openVpnImportError = null
                                        },
                                    ) {
                                        Text(stringResource(R.string.editor_openvpn_remove))
                                    }
                                }
                            }
                        }
                        openVpnImportError?.let { message ->
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        })
}

private const val WIREGUARD_CONFIG_MAX_BYTES = 64 * 1024

/** Reads a picked wg-quick file; null when it is unreadable, empty, or over 64 KiB. */
private fun readWireGuardConfig(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { stream ->
        val bytes = ByteArray(WIREGUARD_CONFIG_MAX_BYTES + 1)
        var total = 0
        while (total < bytes.size) {
            val count = stream.read(bytes, total, bytes.size - total)
            if (count < 0) break
            total += count
        }
        check(total <= WIREGUARD_CONFIG_MAX_BYTES) { "WireGuard config exceeds 64 KiB" }
        String(bytes, 0, total, Charsets.UTF_8)
    }
}.getOrNull()?.takeIf { it.isNotBlank() }

private const val OPENVPN_CONFIG_MAX_BYTES = 256 * 1024

/** Reads a picked .ovpn profile; null when it is unreadable, empty, or over 256 KiB. */
private fun readOpenVpnConfig(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { stream ->
        val bytes = ByteArray(OPENVPN_CONFIG_MAX_BYTES + 1)
        var total = 0
        while (total < bytes.size) {
            val count = stream.read(bytes, total, bytes.size - total)
            if (count < 0) break
            total += count
        }
        check(total <= OPENVPN_CONFIG_MAX_BYTES) { "OpenVPN profile exceeds 256 KiB" }
        String(bytes, 0, total, Charsets.UTF_8)
    }
}.getOrNull()?.takeIf { it.isNotBlank() }

/** A few non-secret lines so the selected config can be recognised later. */
private fun wireGuardPreview(config: String): String {
    val secretKeys = setOf("privatekey", "presharedkey")
    return config.lineSequence()
        .map(String::trim)
        .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith(";") }
        .filterNot { secretKeys.contains(it.substringBefore('=').trim().lowercase()) }
        .take(4)
        .joinToString("\n")
        .take(240)
}
