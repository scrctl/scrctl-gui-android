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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.ConnectionProtocol
import org.scrctl.android.gui.data.looksLikeSpiceCa
import org.scrctl.android.gui.data.DisconnectAction
import org.scrctl.android.gui.data.RemotePlatform
import org.scrctl.android.gui.data.ConnectionAccent
import org.scrctl.android.gui.data.ConnectionGroup
import org.scrctl.android.gui.data.FrameUpdatePolicy
import org.scrctl.android.gui.data.QualityPreset
import org.scrctl.android.gui.data.SshAuthMode
import org.scrctl.android.gui.session.ProxmoxAccount
import org.scrctl.android.gui.session.proxmoxAccount
import org.scrctl.android.gui.session.qualifiedProxmoxUser
import org.scrctl.android.gui.ui.common.ProxmoxLoginDialog
import org.scrctl.android.gui.ui.common.label
import org.scrctl.android.gui.ui.common.summary
import org.scrctl.android.gui.data.SshCredentials
import org.scrctl.android.gui.data.SshKey
import org.scrctl.android.gui.ui.theme.ThemedSystemBarIcons
import org.scrctl.android.gui.ui.theme.autoAccent
import org.scrctl.android.gui.ui.theme.gradient
import org.scrctl.android.gui.ui.theme.labelRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.rfb_ffi.validateOpenvpnProfile

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ConnectionEditorScreen(
    connection: Connection?,
    initialDraft: Connection? = null,
    sshKeys: List<SshKey> = emptyList(),
    groups: List<ConnectionGroup> = emptyList(),
    onSave: (Connection) -> Unit,
    onCancel: () -> Unit,
) {
    ThemedSystemBarIcons()

    val seed = connection ?: initialDraft
    val editorKey = connection?.id ?: initialDraft?.id
    var name by rememberSaveable(editorKey) { mutableStateOf(seed?.name.orEmpty()) }
    var accent by rememberSaveable(editorKey) { mutableStateOf(seed?.accent) }
    val pveSeed = seed?.takeIf { it.isProxmox }
    var directHost by rememberSaveable(editorKey) { mutableStateOf(seed?.takeUnless { it.isProxmox }?.host.orEmpty()) }
    var pveHost by rememberSaveable(editorKey) { mutableStateOf(pveSeed?.host.orEmpty()) }
    var pvePort by rememberSaveable(editorKey) {
        mutableStateOf((pveSeed?.port ?: Connection.DEFAULT_PROXMOX_PORT).toString())
    }
    var pveUser by rememberSaveable(editorKey) { mutableStateOf(pveSeed?.username.orEmpty()) }
    var choosingVm by remember(editorKey) { mutableStateOf(false) }
    var protocol by rememberSaveable(editorKey) { mutableStateOf(seed?.protocol ?: ConnectionProtocol.Vnc) }
    val pve = protocol == ConnectionProtocol.Proxmox
    val directSpice = protocol == ConnectionProtocol.SpiceTls
    val spice = directSpice || pve
    val host = if (pve) pveHost else directHost
    // Switching protocol never reuses the other endpoint's port or secret.
    val vncSeed = seed?.takeIf { it.protocol == ConnectionProtocol.Vnc }
    val spiceSeed = seed?.takeIf { it.protocol == ConnectionProtocol.SpiceTls }
    var vncPort by rememberSaveable(editorKey) {
        mutableStateOf((vncSeed?.port ?: Connection.DEFAULT_VNC_PORT).toString())
    }
    var tlsPort by rememberSaveable(editorKey) {
        mutableStateOf((spiceSeed?.port ?: Connection.DEFAULT_SPICE_TLS_PORT).toString())
    }
    val port = when {
        pve -> pvePort
        directSpice -> tlsPort
        else -> vncPort
    }
    var vncPassword by rememberSaveable(editorKey) { mutableStateOf(vncSeed?.vncPassword.orEmpty()) }
    var spiceTicket by rememberSaveable(editorKey) { mutableStateOf(spiceSeed?.vncPassword.orEmpty()) }
    var spiceCa by rememberSaveable(editorKey) { mutableStateOf(spiceSeed?.spiceCaPem.orEmpty()) }
    val invalidCa = directSpice && !looksLikeSpiceCa(spiceCa)
    var quality by rememberSaveable(editorKey) {
        mutableStateOf(seed?.quality ?: QualityPreset.Balanced)
    }
    var frameUpdatePolicy by rememberSaveable(editorKey) {
        mutableStateOf(seed?.frameUpdatePolicy ?: FrameUpdatePolicy.Auto)
    }
    var startInObserveMode by rememberSaveable(editorKey) {
        mutableStateOf(seed?.startInObserveMode ?: false)
    }
    var rememberSelectedDisplay by rememberSaveable(editorKey) {
        mutableStateOf(seed?.rememberSelectedDisplay ?: true)
    }
    var disconnectAction by rememberSaveable(editorKey) { mutableStateOf(seed?.disconnectAction ?: DisconnectAction.None) }
    var platform by rememberSaveable(editorKey) { mutableStateOf(seed?.platform ?: RemotePlatform.Other) }
    var sharedClipboard by rememberSaveable(editorKey) { mutableStateOf(vncSeed?.sharedClipboard ?: true) }
    var spiceClipboard by rememberSaveable(editorKey) { mutableStateOf(spiceSeed?.sharedClipboard == true) }
    var pveClipboard by rememberSaveable(editorKey) { mutableStateOf(pveSeed?.sharedClipboard == true) }
    val sharing = when {
        pve -> pveClipboard
        directSpice -> spiceClipboard
        else -> sharedClipboard
    }
    var keepScreenAwake by rememberSaveable(editorKey) {
        mutableStateOf(seed?.keepScreenAwake ?: false)
    }
    var zoomEnabled by rememberSaveable(editorKey) {
        mutableStateOf(seed?.zoomEnabled ?: true)
    }
    var remoteScalePercent by rememberSaveable(editorKey) {
        mutableStateOf(seed?.remoteScalePercent ?: 100)
    }
    var remoteScaleMenuOpen by remember { mutableStateOf(false) }
    var username by rememberSaveable(editorKey) {
        mutableStateOf(vncSeed?.username.orEmpty())
    }
    var groupId by rememberSaveable(editorKey) { mutableStateOf(seed?.groupId) }
    var groupMenuExpanded by remember { mutableStateOf(false) }
    var sshEnabled by rememberSaveable(editorKey) { mutableStateOf(seed?.ssh != null) }
    var sshHost by rememberSaveable(editorKey) {
        mutableStateOf(seed?.ssh?.host.orEmpty())
    }
    var sshUsername by rememberSaveable(editorKey) {
        mutableStateOf(seed?.ssh?.username.orEmpty())
    }
    var sshPassword by rememberSaveable(editorKey) {
        mutableStateOf(seed?.ssh?.password.orEmpty())
    }
    var sshPort by rememberSaveable(editorKey) {
        mutableStateOf((seed?.ssh?.port ?: SshCredentials.DEFAULT_SSH_PORT).toString())
    }
    var sshFingerprint by rememberSaveable(editorKey) {
        mutableStateOf(seed?.ssh?.hostKeyFingerprint.orEmpty())
    }
    var sshAuthMode by rememberSaveable(editorKey) {
        mutableStateOf(seed?.ssh?.authMode ?: SshAuthMode.Password)
    }
    var sshKeyId by rememberSaveable(editorKey) {
        mutableStateOf(seed?.ssh?.keyId.orEmpty())
    }
    var wireGuardConfig by rememberSaveable(editorKey) {
        mutableStateOf<String?>(seed?.wireGuardConfig)
    }
    var wireGuardFileName by rememberSaveable(editorKey) {
        mutableStateOf<String?>(null)
    }
    var wireGuardImportFailed by remember { mutableStateOf(false) }
    var openVpnConfig by rememberSaveable(editorKey) {
        mutableStateOf<String?>(seed?.openVpnConfig)
    }
    var openVpnFileName by rememberSaveable(editorKey) {
        mutableStateOf<String?>(null)
    }
    var openVpnSummary by rememberSaveable(editorKey) { mutableStateOf<String?>(null) }
    var openVpnImportError by rememberSaveable(editorKey) { mutableStateOf<String?>(null) }
    var keyMenuExpanded by remember { mutableStateOf(false) }
    var validate by rememberSaveable { mutableStateOf(false) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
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

    val nameError = if (!pve && name.isBlank()) R.string.editor_error_required else null
    val hostError = when {
        host.isBlank() -> R.string.editor_error_required
        host.any(Char::isWhitespace) || "://" in host || (pve && host.any { it in "/?#@" }) -> R.string.editor_error_host
        else -> null
    }
    val portNumber = port.toIntOrNull()
    val portError = when {
        port.isBlank() -> R.string.editor_error_required
        portNumber == null || portNumber !in 1..65535 -> R.string.editor_error_port
        else -> null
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
    val hasWireGuard = !wireGuardConfig.isNullOrBlank()
    val hasOpenVpn = !openVpnConfig.isNullOrBlank()
    val wireGuardConflict = hasWireGuard && (sshEnabled || hasOpenVpn)
    val openVpnConflict = hasOpenVpn && (sshEnabled || hasWireGuard)
    val spiceTunnel = spice && (sshEnabled || hasWireGuard || hasOpenVpn)
    val tunnelConflict = wireGuardConflict || openVpnConflict || spiceTunnel

    val account = ProxmoxAccount(host.trim(), portNumber ?: 0, qualifiedProxmoxUser(pveUser))
    val savedVm = pveSeed?.takeIf { it.proxmoxAccount.copy(fingerprint = null) == account }
    val canChoose = pve && account.valid && hostError == null && !tunnelConflict
    val needsVm = pve && savedVm?.proxmoxVmId == null
    fun save(vmId: Int?, machineName: String?, fingerprint: String?) {
        validate = true
        if (tunnelConflict) {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(
                    if (spiceTunnel) R.string.spice_tunnel_unsupported else R.string.editor_tunnel_conflict,
                ))
            }
        }
        if (nameError == null && hostError == null && portError == null &&
            sshUsernameError == null && sshPortError == null && sshKeyError == null &&
            !tunnelConflict && !invalidCa && protocol != ConnectionProtocol.Unsupported &&
            (!pve || canChoose)
        ) {
            if (pve && vmId == null) {
                choosingVm = true
                return
            }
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
            val draft = (connection ?: initialDraft ?: Connection(name = "", host = "")).copy(
                name = name.trim().ifBlank { machineName.orEmpty().ifBlank { "VM $vmId" } },
                accent = accent,
                host = host.trim(),
                protocol = protocol,
                port = checkNotNull(portNumber),
                username = when {
                    pve -> account.username
                    directSpice -> ""
                    else -> username.trim()
                },
                vncPassword = when {
                    pve -> ""
                    directSpice -> spiceTicket
                    else -> vncPassword
                },
                spiceCaPem = spiceCa.trim().takeIf { directSpice && it.isNotEmpty() },
                proxmoxVmId = vmId.takeIf { pve },
                proxmoxFingerprint = fingerprint.takeIf { pve },
                quality = quality,
                frameUpdatePolicy = frameUpdatePolicy,
                rememberSelectedDisplay = rememberSelectedDisplay,
                zoomEnabled = zoomEnabled,
                remoteScalePercent = remoteScalePercent,
                keepScreenAwake = keepScreenAwake,
                startInObserveMode = startInObserveMode,
                platform = platform,
                disconnectAction = disconnectAction.takeIf { it in DisconnectAction.options(platform) } ?: DisconnectAction.None,
                sharedClipboard = sharing,
                groupId = groupId,
                ssh = ssh,
                wireGuardConfig = wireGuardConfig?.takeIf { it.isNotBlank() },
                openVpnConfig = openVpnConfig?.takeIf { it.isNotBlank() },
            )
            onSave(draft)
        }
    }

    if (choosingVm && canChoose) {
        ProxmoxLoginDialog(
            account = savedVm?.proxmoxAccount ?: account,
            onCancel = { choosingVm = false },
            onSelect = { machine, fingerprint ->
                choosingVm = false
                save(machine.vmId.toInt(), machine.name, fingerprint)
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(
                            if (connection == null) {
                                R.string.editor_new_title
                            } else {
                                R.string.editor_edit_title
                            },
                        ),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.editor_cancel),
                        )
                    }
                },
                actions = {
                    TextButton(onClick = { save(savedVm?.proxmoxVmId, null, savedVm?.proxmoxFingerprint) }) {
                        Text(stringResource(if (needsVm) R.string.pve_choose else R.string.editor_save))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.editor_name)) },
                    placeholder = { Text(stringResource(if (pve) R.string.pve_name else R.string.editor_name_placeholder)) },
                    singleLine = true,
                    isError = validate && nameError != null,
                    supportingText = if (validate && nameError != null) {
                        { Text(stringResource(nameError)) }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next,
                    ),
                )

                Text(stringResource(R.string.editor_protocol), style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = protocol == ConnectionProtocol.Vnc,
                        onClick = { protocol = ConnectionProtocol.Vnc },
                        label = { Text("VNC") },
                    )
                    FilterChip(
                        selected = directSpice,
                        onClick = { protocol = ConnectionProtocol.SpiceTls },
                        label = { Text(stringResource(R.string.editor_spice_tls)) },
                    )
                    FilterChip(
                        selected = pve,
                        onClick = { protocol = ConnectionProtocol.Proxmox },
                        label = { Text(stringResource(R.string.pve_title)) },
                    )
                }
                if (protocol == ConnectionProtocol.Unsupported || spiceTunnel) {
                    Text(
                        stringResource(if (spiceTunnel) R.string.spice_tunnel_unsupported else R.string.protocol_unsupported),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (directSpice) {
                    Text(stringResource(R.string.editor_spice_scope), style = MaterialTheme.typography.bodySmall)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { if (pve) pveHost = it else directHost = it },
                        modifier = Modifier.weight(1f),
                        label = { Text(stringResource(R.string.editor_host)) },
                        placeholder = { Text(stringResource(R.string.editor_host_placeholder)) },
                        singleLine = true,
                        isError = validate && hostError != null,
                        supportingText = if (validate && hostError != null) {
                            { Text(stringResource(hostError)) }
                        } else {
                            null
                        },
                        keyboardOptions = KeyboardOptions(
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Next,
                        ),
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { value ->
                            val digits = value.filter(Char::isDigit)
                            when {
                                pve -> pvePort = digits
                                directSpice -> tlsPort = digits
                                else -> vncPort = digits
                            }
                        },
                        modifier = Modifier.width(112.dp),
                        label = { Text(stringResource(if (directSpice) R.string.editor_tls_port else R.string.editor_port)) },
                        singleLine = true,
                        isError = validate && portError != null,
                        supportingText = if (validate && portError != null) {
                            { Text(stringResource(portError)) }
                        } else {
                            null
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Next,
                        ),
                    )
                }

                if (pve) {
                    OutlinedTextField(
                        value = pveUser,
                        onValueChange = { pveUser = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.editor_username)) },
                        placeholder = { Text("user@pam") },
                        singleLine = true,
                        isError = validate && !account.valid && hostError == null && portError == null,
                        supportingText = {
                            if (pveUser.isNotBlank() && '@' !in pveUser) {
                                Text(stringResource(R.string.pve_account_preview, account.username))
                            } else {
                                Text(stringResource(R.string.pve_username_hint))
                            }
                        },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    )
                    OutlinedButton(
                        onClick = { choosingVm = true },
                        enabled = canChoose,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(savedVm?.proxmoxVmId?.let { stringResource(R.string.pve_change, it) }
                            ?: stringResource(R.string.pve_choose))
                    }
                } else if (directSpice) {
                    PasswordField(
                        value = spiceTicket,
                        onValueChange = { spiceTicket = it },
                        label = stringResource(R.string.editor_spice_ticket),
                        supportingText = stringResource(R.string.editor_optional),
                    )
                    OutlinedTextField(
                        value = spiceCa,
                        onValueChange = { spiceCa = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.editor_spice_ca)) },
                        supportingText = {
                            Text(stringResource(if (invalidCa) R.string.spice_invalid_ca else R.string.editor_spice_ca_hint))
                        },
                        isError = invalidCa,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                        minLines = 2,
                        maxLines = 5,
                    )
                } else OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.editor_username)) },
                    singleLine = true,
                    supportingText = { Text(stringResource(R.string.editor_username_optional)) },
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.editor_group),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Box {
                        OutlinedButton(
                            onClick = { groupMenuExpanded = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = groups.firstOrNull { it.id == groupId }?.name
                                    ?: stringResource(R.string.editor_group_none),
                            )
                        }
                        DropdownMenu(
                            expanded = groupMenuExpanded,
                            onDismissRequest = { groupMenuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.editor_group_none)) },
                                onClick = {
                                    groupId = null
                                    groupMenuExpanded = false
                                },
                            )
                            groups.forEach { group ->
                                DropdownMenuItem(
                                    text = { Text(group.name) },
                                    onClick = {
                                        groupId = group.id
                                        groupMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }

                RemotePlatformPicker(platform) {
                    platform = it
                    if (disconnectAction !in DisconnectAction.options(it)) disconnectAction = DisconnectAction.None
                }
                if (DisconnectAction.options(platform).size > 1) {
                    DisconnectActionPicker(platform, disconnectAction) { disconnectAction = it }
                }

                if (!spice) PasswordField(
                    value = vncPassword,
                    onValueChange = { vncPassword = it },
                    label = stringResource(R.string.editor_vnc_password),
                    supportingText = stringResource(R.string.editor_optional),
                )

                Text(
                    text = stringResource(R.string.editor_color),
                    style = MaterialTheme.typography.titleMedium,
                )
                val effectiveAccent = accent ?: autoAccent(
                    name.ifBlank { seed?.name.orEmpty() },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ConnectionAccent.entries.forEach { option ->
                        val selected = option == effectiveAccent
                        val gradient = option.gradient
                        val label = stringResource(option.labelRes)
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .then(
                                    if (selected) {
                                        Modifier.border(
                                            2.dp,
                                            MaterialTheme.colorScheme.onSurface,
                                            CircleShape,
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = { accent = option },
                                )
                                .semantics { contentDescription = label },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            listOf(gradient.start, gradient.end),
                                        ),
                                    ),
                            )
                        }
                    }
                }

                if (!spice) {
                    Text(
                        text = stringResource(R.string.settings_streaming),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    QualityPreset.entries.forEach { preset ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = quality == preset,
                                    role = Role.RadioButton,
                                    onClick = { quality = preset },
                                )
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = quality == preset, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(preset.label(), style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    preset.summary(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    Text(
                        text = stringResource(R.string.frame_update_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = stringResource(R.string.frame_update_availability),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FrameUpdatePolicy.entries.forEach { policy ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = frameUpdatePolicy == policy,
                                    role = Role.RadioButton,
                                    onClick = { frameUpdatePolicy = policy },
                                )
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = frameUpdatePolicy == policy, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(policy.label(), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = rememberSelectedDisplay,
                            role = Role.Switch,
                            onValueChange = { rememberSelectedDisplay = it },
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.editor_remember_selected_display),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = rememberSelectedDisplay, onCheckedChange = null)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = zoomEnabled,
                            role = Role.Switch,
                            onValueChange = { zoomEnabled = it },
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.editor_zoom_toggle),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            text = stringResource(R.string.editor_zoom_description),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = zoomEnabled, onCheckedChange = null)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.editor_remote_system_scale), Modifier.weight(1f))
                    Box {
                        OutlinedButton(onClick = { remoteScaleMenuOpen = true }) {
                            Text(stringResource(R.string.editor_scale_percent, remoteScalePercent))
                        }
                        DropdownMenu(
                            expanded = remoteScaleMenuOpen,
                            onDismissRequest = { remoteScaleMenuOpen = false },
                        ) {
                            listOf(100, 125, 150, 175, 200, 225, 250, 300, 350, 400).forEach { percent ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.editor_scale_percent, percent)) },
                                    onClick = {
                                        remoteScalePercent = percent
                                        remoteScaleMenuOpen = false
                                    },
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = keepScreenAwake,
                            role = Role.Switch,
                            onValueChange = { keepScreenAwake = it },
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.editor_keep_screen_awake),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            stringResource(R.string.editor_keep_screen_awake_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = keepScreenAwake, onCheckedChange = null)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = startInObserveMode,
                            role = Role.Switch,
                            onValueChange = { startInObserveMode = it },
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.editor_start_in_observe_mode),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            text = stringResource(if (spice) R.string.spice_observe_hint else R.string.editor_observe_description),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = startInObserveMode, onCheckedChange = null)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(value = sharing, role = Role.Switch, onValueChange = {
                            when {
                                pve -> pveClipboard = it
                                directSpice -> spiceClipboard = it
                                else -> sharedClipboard = it
                            }
                        })
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.editor_shared_clipboard), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(if (spice) R.string.spice_clipboard_hint else R.string.editor_shared_clipboard_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = sharing, onCheckedChange = null)
                }
                if (spice) {
                    Spacer(Modifier.height(24.dp))
                    return@Column
                }


                HorizontalDivider(Modifier.padding(vertical = 4.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = sshEnabled,
                            role = Role.Switch,
                            onValueChange = { sshEnabled = it },
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.editor_ssh_toggle),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(R.string.editor_ssh_description),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = sshEnabled, onCheckedChange = null)
                }

                AnimatedVisibility(visible = sshEnabled) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = sshHost,
                            onValueChange = { sshHost = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.editor_ssh_host)) },
                            singleLine = true,
                            supportingText = {
                                Text(stringResource(R.string.editor_ssh_host_help))
                            },
                            keyboardOptions = KeyboardOptions(
                                autoCorrectEnabled = false,
                                imeAction = ImeAction.Next,
                            ),
                        )
                        OutlinedTextField(
                            value = sshUsername,
                            onValueChange = { sshUsername = it },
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
                            onValueChange = { sshPort = it.filter(Char::isDigit) },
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

                HorizontalDivider(Modifier.padding(vertical = 4.dp))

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
                    if (wireGuardConflict) {
                        Text(
                            text = stringResource(R.string.editor_wireguard_conflict),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }

                HorizontalDivider(Modifier.padding(vertical = 4.dp))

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
                    if (openVpnConflict) {
                        Text(
                            text = stringResource(R.string.editor_openvpn_conflict),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
internal fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    supportingText: String,
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    val showLabel = stringResource(R.string.editor_show_password)
    val hideLabel = stringResource(R.string.editor_hide_password)

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (visible) {
            VisualTransformation.None
        } else {
            PasswordVisualTransformation()
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done,
        ),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    imageVector = if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    contentDescription = if (visible) hideLabel else showLabel,
                )
            }
        },
        supportingText = { Text(supportingText) },
    )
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
