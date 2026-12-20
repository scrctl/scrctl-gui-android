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
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.ConnectionProtocol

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
    title: @Composable (T) -> String, currentTitle: String? = null, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        ChoiceAnchor(label, currentTitle ?: title(selected)) { expanded = true }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    modifier = Modifier.semantics { this.selected = option == selected },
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
        if (!quick) {
            add(ConnectionProtocol.SpiceTls)
            add(ConnectionProtocol.Proxmox)
        }
    }
    ChoiceRow(stringResource(R.string.editor_protocol), selected, options, {
        when (it) {
            ConnectionProtocol.Vnc -> "VNC"
            ConnectionProtocol.MacHighPerformance -> stringResource(R.string.hp_name)
            ConnectionProtocol.SpiceTls -> stringResource(R.string.editor_spice_tls)
            ConnectionProtocol.Proxmox -> stringResource(R.string.pve_title)
            ConnectionProtocol.Unsupported -> stringResource(R.string.protocol_unsupported)
        }
    }, currentTitle = if (selected == ConnectionProtocol.MacHighPerformance) {
        stringResource(R.string.editor_hp_compact)
    } else null, onSelect = onSelect)
}

@Composable
internal fun ResolutionPicker(selected: String, onSelect: (String) -> Unit) {
    ChoiceRow(stringResource(R.string.editor_resolution), selected, listOf("720p", "1080p", "4k"),
        { if (it == "4k") "4K" else it }, onSelect = onSelect)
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
