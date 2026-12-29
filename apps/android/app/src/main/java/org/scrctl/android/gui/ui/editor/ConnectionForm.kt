package org.scrctl.android.gui.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.scrctl.android.gui.data.HpDisplay
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.ConnectionProtocol
import org.scrctl.android.gui.data.SunshineDecoders
import org.scrctl.android.gui.data.SunshineProfile

@Composable
internal fun FormSection(title: Int, collapsible: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = if (collapsible) Modifier.clickable(role = Role.Button) { expanded = !expanded }
                .heightIn(min = 48.dp) else Modifier,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary)
            if (collapsible) Icon(Icons.Default.ArrowDropDown, null, Modifier.rotate(if (expanded) 180f else 0f))
        }
        if (!collapsible || expanded) {
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
            }
        }
    }
}

@Composable
internal fun ChoiceAnchor(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(value, Modifier.weight(1f), textAlign = TextAlign.End,
            color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
        Icon(Icons.Default.ArrowDropDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun <T> ChoiceRow(label: String, selected: T, options: List<T>,
    title: @Composable (T) -> String, currentTitle: String? = null,
    enabled: (T) -> Boolean = { true }, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        ChoiceAnchor(label, currentTitle ?: title(selected)) { expanded = true }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    modifier = Modifier.semantics { this.selected = option == selected },
                    enabled = enabled(option),
                    text = { Text(title(option)) },
                    trailingIcon = { if (option == selected) Icon(Icons.Default.Check, null) },
                    onClick = { expanded = false; onSelect(option) },
                )
            }
        }
    }
}

@Composable
internal fun ProtocolPicker(selected: ConnectionProtocol, quick: Boolean = false, onSelect: (ConnectionProtocol) -> Unit) {
    val options = buildList {
        add(ConnectionProtocol.Vnc)
        add(ConnectionProtocol.MacHighPerformance)
        add(ConnectionProtocol.Sunshine)
        if (!quick) {
            add(ConnectionProtocol.SpiceTls)
            add(ConnectionProtocol.Proxmox)
        }
    }
    ChoiceRow(stringResource(R.string.editor_protocol), selected, options, {
        when (it) {
            ConnectionProtocol.Vnc -> "VNC"
            ConnectionProtocol.MacHighPerformance -> stringResource(R.string.hp_name)
            ConnectionProtocol.Sunshine -> stringResource(R.string.sunshine_name)
            ConnectionProtocol.SpiceTls -> stringResource(R.string.editor_spice_tls)
            ConnectionProtocol.Proxmox -> stringResource(R.string.pve_title)
            ConnectionProtocol.Unsupported -> stringResource(R.string.protocol_unsupported)
        }
    }, currentTitle = if (selected == ConnectionProtocol.MacHighPerformance) {
        stringResource(R.string.editor_hp_compact)
    } else null, enabled = { it.engine?.available == true }, onSelect = onSelect)
}

@Composable
internal fun SunshineOptions(
    profile: SunshineProfile, onProfile: (SunshineProfile) -> Unit,
    hevc: Boolean, onHevc: (Boolean) -> Unit,
    audio: Boolean, onAudio: (Boolean) -> Unit,
) {
    val available = remember(profile) { SunshineDecoders.hevc(profile) }
    ChoiceRow(stringResource(R.string.editor_resolution), profile, SunshineProfile.entries, {
        stringResource(R.string.sunshine_profile, it.height, it.fps, it.bitrateKbps / 1000)
    }, onSelect = onProfile)
    ChoiceRow(stringResource(R.string.sunshine_codec), hevc && available, listOf(false, true), {
        if (it) stringResource(R.string.sunshine_hevc) else "H.264"
    }, enabled = { !it || available }, onSelect = onHevc)
    FormSwitch(audio, R.string.sunshine_audio, onAudio)
}

@Composable
internal fun HpBandwidthPicker(value: Int, onSelect: (Int) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { expanded = !expanded }
        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.hp_more_display), Modifier.weight(1f))
        Icon(Icons.Default.ArrowDropDown, null, Modifier.rotate(if (expanded) 180f else 0f))
    }
    if (!expanded) return
    Text(stringResource(R.string.hp_rate_hint), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    var custom by rememberSaveable { mutableStateOf(false) }
    ChoiceRow(stringResource(R.string.hp_bandwidth), value.coerceAtMost(3), listOf(0,1,2,3),
        { stringResource(when (it) {
            0 -> R.string.hp_auto_rate
            1 -> R.string.hp_save_rate
            2 -> R.string.hp_quality_rate
            else -> R.string.hp_custom_rate
        }) }, currentTitle = if (value >= 1000) "${value / 1000} Mb/s" else null) {
        if (it == 3) custom = true else onSelect(it)
    }
    if (custom) {
        var input by rememberSaveable { mutableStateOf(if (value >= 1000) (value / 1000).toString() else "15") }
        val rate = input.toIntOrNull()?.takeIf { it in 1..60 }
        AlertDialog(onDismissRequest = { custom = false },
            title = { Text(stringResource(R.string.hp_bandwidth)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(input, { input = it.filter(Char::isDigit).take(2) },
                        label = { Text("1–60 Mb/s") }, singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                    Text(stringResource(R.string.hp_rate_hint))
                }
            },
            confirmButton = { TextButton(enabled = rate != null, onClick = {
                rate?.let { onSelect(it * 1000) }
                custom = false
            }) { Text(stringResource(android.R.string.ok)) } },
            dismissButton = { TextButton(onClick = { custom = false }) { Text(stringResource(android.R.string.cancel)) } })
    }
}

@Composable
internal fun ResolutionPicker(selected: String, onSelect: (String) -> Unit) {
    val display = HpDisplay.parse(selected) ?: checkNotNull(HpDisplay.parse("1080p"))
    val mode = display.mode
    var custom by rememberSaveable { mutableStateOf(false) }
    val choices = listOf("fit", "720p", "1080p", "4k", "custom")
    ChoiceRow(stringResource(R.string.editor_resolution), if (mode in choices) mode else "custom", choices,
        { when (it) {
            "fit" -> stringResource(R.string.hp_fit)
            "custom" -> stringResource(R.string.hp_custom)
            "4k" -> "4K"
            else -> it
        } }, currentTitle = if (mode !in choices) mode.replace("x"," × ") else null) {
        if (it == "custom") custom = true
        else onSelect(HpDisplay.parse("$it@${display.scale}")?.encode() ?: it)
    }
    val scales = if (HpDisplay.parse("$mode@2") != null) listOf(1,2) else listOf(1)
    ChoiceRow(stringResource(R.string.hp_density), display.scale, scales,
        { if (it == 1) "1×" else "2× HiDPI" }) { onSelect(display.copy(scale = it).encode()) }
    if (custom) {
        var w by rememberSaveable { mutableStateOf(display.width.takeIf { it > 0 }?.toString().orEmpty()) }
        var h by rememberSaveable { mutableStateOf(display.height.takeIf { it > 0 }?.toString().orEmpty()) }
        val result = HpDisplay.parse("${w}x$h@${display.scale}")
        AlertDialog(onDismissRequest = { custom = false }, title = { Text(stringResource(R.string.hp_custom)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val keyboard = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
                    OutlinedTextField(w, { w = it.filter(Char::isDigit).take(4) }, label = { Text(stringResource(R.string.hp_width)) }, keyboardOptions = keyboard, singleLine = true)
                    OutlinedTextField(h, { h = it.filter(Char::isDigit).take(4) }, label = { Text(stringResource(R.string.hp_height)) }, keyboardOptions = keyboard, singleLine = true)
                    Text(if (result == null) stringResource(R.string.hp_limits,3840/display.scale,2160/display.scale)
                        else "${result.width * result.scale} × ${result.height * result.scale} px")
                }
            }, confirmButton = {
                TextButton(enabled = result != null, onClick = { result?.let { onSelect(it.encode()) }; custom = false }) { Text(stringResource(android.R.string.ok)) }
            }, dismissButton = { TextButton(onClick = { custom = false }) { Text(stringResource(android.R.string.cancel)) } })
    }
}

@Composable
internal fun UsernameMenu(protocol: ConnectionProtocol, query: String, host: String = "", select: (String) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = org.scrctl.android.gui.data.ConnectionStore.shared(context)
    var names by remember(store, protocol, host) { mutableStateOf(store.usernameChoices(protocol, host)) }
    if (names.isEmpty()) return
    var expanded by remember(protocol) { mutableStateOf(false) }
    Box {
        IconButton(onClick = { names = store.usernameChoices(protocol, host); expanded = true }) {
            Icon(Icons.Default.ArrowDropDown, stringResource(R.string.username_history))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            val matches = names.filter { it.startsWith(query.trim(), ignoreCase = true) }
            val choices = if (matches.isEmpty() || query in names) names else matches
            choices.forEach { name ->
                DropdownMenuItem(text = { Text(name) }, trailingIcon = {
                    IconButton(onClick = {
                        store.forgetUsername(name)
                        names = store.usernameChoices(protocol, host)
                    }) {
                        Icon(Icons.Default.Close, stringResource(R.string.forget_username, name))
                    }
                }, onClick = {
                    expanded = false
                    select(name)
                })
            }
        }
    }
}
