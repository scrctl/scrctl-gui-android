package org.scrctl.android.gui.ui.editor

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
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.privateMacAddress
import org.scrctl.android.gui.data.validHpField
import org.scrctl.android.gui.data.ConnectionProtocol
import org.scrctl.android.gui.data.looksLikeSpiceCa
import org.scrctl.android.gui.data.DisconnectAction
import org.scrctl.android.gui.data.RemotePlatform
import org.scrctl.android.gui.data.ConnectionAccent
import org.scrctl.android.gui.data.ConnectionGroup
import org.scrctl.android.gui.data.FrameUpdatePolicy
import org.scrctl.android.gui.data.QualityPreset
import org.scrctl.android.gui.session.ProxmoxAccount
import org.scrctl.android.gui.session.proxmoxAccount
import org.scrctl.android.gui.session.qualifiedProxmoxUser
import org.scrctl.android.gui.ui.common.ProxmoxLoginDialog
import org.scrctl.android.gui.ui.common.label
import org.scrctl.android.gui.ui.common.summary
import org.scrctl.android.gui.data.SshKey
import org.scrctl.android.gui.ui.theme.ThemedSystemBarIcons
import org.scrctl.android.gui.ui.theme.autoAccent
import org.scrctl.android.gui.ui.theme.gradient
import org.scrctl.android.gui.ui.theme.labelRes
import kotlinx.coroutines.launch

import androidx.compose.runtime.collectAsState
import org.scrctl.android.gui.data.ConnectionStore
import org.scrctl.android.gui.data.accepts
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
    val hp = protocol == ConnectionProtocol.MacHighPerformance
    val hpSeed = seed?.takeIf { it.isHp }
    var hpUser by rememberSaveable(editorKey) { mutableStateOf(hpSeed?.username.orEmpty()) }
    var hpSize by rememberSaveable(editorKey) { mutableStateOf(hpSeed?.hpSize ?: "1080p") }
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
        hp -> "5900"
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
    val library = ConnectionStore.shared(LocalContext.current)
    val tunnels by library.tunnels.collectAsState()
    var tunnelId by rememberSaveable(editorKey) { mutableStateOf(seed?.tunnelId) }
    var keepInline by rememberSaveable(editorKey) { mutableStateOf(seed?.hasInlineTunnel == true) }
    val selected = tunnels.singleOrNull { it.id == tunnelId }
    val savedHp = hpSeed?.takeIf { hp && it.host == host.trim() && it.username == hpUser.trim() &&
        it.tunnelId == tunnelId && it.hpTunnelRevision == selected?.revision }
    var hpPassword by remember(editorKey, hp, host, hpUser, tunnelId, selected?.revision) {
        mutableStateOf(savedHp?.hpPassword.orEmpty())
    }
    var hpRemember by remember(editorKey, hp, host, hpUser, tunnelId, selected?.revision) {
        mutableStateOf(savedHp?.hpPassword?.isNotEmpty() == true)
    }
    val hpInvalid = hp && (!validHpField(hpUser.trim()) || (hpRemember && !validHpField(hpPassword)))
    val unsupportedTunnel = (keepInline && (hp || spice || tunnelId != null)) ||
        (tunnelId != null && (selected == null || !protocol.accepts(selected.kind)))
    var validate by rememberSaveable { mutableStateOf(false) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val nameError = if (!pve && name.isBlank()) R.string.editor_error_required else null
    val hostError = when {
        hp && !privateMacAddress(host.trim()) -> R.string.hp_address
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
    val account = ProxmoxAccount(host.trim(), portNumber ?: 0, qualifiedProxmoxUser(pveUser),
        tunnelId = tunnelId, tunnelRevision = selected?.revision)
    val savedVm = pveSeed?.takeIf { it.proxmoxAccount.copy(fingerprint = null, tunnelRevision = selected?.revision) == account }
    var pvePassword by remember(editorKey, account) { mutableStateOf(savedVm?.proxmoxPassword.orEmpty()) }
    val canChoose = pve && account.valid && hostError == null && !unsupportedTunnel
    val needsVm = pve && savedVm?.proxmoxVmId == null
    fun save(vmId: Int?, machineName: String?, fingerprint: String?) {
        validate = true
        if (unsupportedTunnel) {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(
                    R.string.spice_tunnel_unsupported,
                ))
            }
        }
        if (!hpInvalid && nameError == null && hostError == null && portError == null &&
            !unsupportedTunnel && !invalidCa && protocol != ConnectionProtocol.Unsupported &&
            (!pve || canChoose)
        ) {
            if (pve && vmId == null) {
                choosingVm = true
                return
            }
            val draft = (connection ?: initialDraft ?: Connection(name = "", host = "")).copy(
                name = name.trim().ifBlank { machineName.orEmpty().ifBlank { "VM $vmId" } },
                accent = accent,
                host = host.trim(),
                protocol = protocol,
                port = checkNotNull(portNumber),
                username = when {
                    hp -> hpUser.trim()
                    pve -> account.username
                    directSpice -> ""
                    else -> username.trim()
                },
                hpPassword = if (hp && hpRemember) hpPassword else "",
                hpTunnelRevision = selected?.revision.takeIf { hp },
                hpSize = hpSize,
                vncPassword = when {
                    hp || pve -> ""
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
                platform = if (hp) RemotePlatform.MacOS else platform,
                disconnectAction = disconnectAction.takeIf { !hp && it in DisconnectAction.options(platform) } ?: DisconnectAction.None,
                sharedClipboard = !hp && sharing,
                groupId = groupId,
                tunnelId = tunnelId,
                proxmoxPassword = if (pve) pvePassword else "",
                ssh = seed?.ssh.takeIf { keepInline },
                wireGuardConfig = seed?.wireGuardConfig.takeIf { keepInline },
                openVpnConfig = seed?.openVpnConfig.takeIf { keepInline },
            )
            onSave(draft)
        }
    }

    if (choosingVm && canChoose) {
        ProxmoxLoginDialog(
            account = account.copy(fingerprint = savedVm?.proxmoxFingerprint),
            initialPassword = pvePassword,
            onCancel = { choosingVm = false },
            onSelect = { machine, fingerprint, savedPassword ->
                pvePassword = savedPassword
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
                    FilterChip(selected = hp, onClick = { protocol = ConnectionProtocol.MacHighPerformance },
                        label = { Text(stringResource(R.string.hp_name)) })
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
                TunnelPicker(protocol, tunnels, tunnelId, keepInline, seed, sshKeys) { id, preserve ->
                    tunnelId = id
                    keepInline = preserve
                }
                if (protocol == ConnectionProtocol.Unsupported || unsupportedTunnel) {
                    Text(
                        stringResource(if (unsupportedTunnel) R.string.spice_tunnel_unsupported else R.string.protocol_unsupported),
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
                    if (!hp) OutlinedTextField(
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
                    PasswordField(
                        value = pvePassword,
                        onValueChange = { pvePassword = it },
                        label = stringResource(R.string.pve_password),
                        supportingText = stringResource(R.string.pve_encrypted),
                    )
                    OutlinedButton(
                        onClick = { choosingVm = true },
                        enabled = canChoose,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(savedVm?.proxmoxVmId?.let { stringResource(R.string.pve_change, it) }
                            ?: stringResource(R.string.pve_choose))
                    }
                } else if (hp) {
                    Text(stringResource(R.string.hp_trust), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = hpUser, onValueChange = { hpUser = it }, singleLine = true,
                        label = { Text(stringResource(R.string.editor_username)) },
                        isError = validate && !validHpField(hpUser.trim()), modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.hp_remember), modifier = Modifier.weight(1f))
                        Switch(checked = hpRemember, onCheckedChange = { hpRemember = it; if (!it) hpPassword = "" })
                    }
                    if (hpRemember) PasswordField(hpPassword, { hpPassword = it },
                        label = stringResource(R.string.hp_password), supportingText = stringResource(R.string.hp_store))
                    if (validate && hpInvalid) Text(stringResource(R.string.hp_invalid), color = MaterialTheme.colorScheme.error)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("720p", "1080p", "4k").forEach { size ->
                            FilterChip(selected = hpSize == size, onClick = { hpSize = size }, label = { Text(if (size == "4k") "4K" else size) })
                        }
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

                if (!hp) RemotePlatformPicker(platform) {
                    platform = it
                    if (disconnectAction !in DisconnectAction.options(it)) disconnectAction = DisconnectAction.None
                }
                if (!hp && DisconnectAction.options(platform).size > 1) {
                    DisconnectActionPicker(platform, disconnectAction) { disconnectAction = it }
                }

                if (!hp && !spice) PasswordField(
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

                if (!hp && !spice) {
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

                if (!hp) {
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

                if (!hp) Row(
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
