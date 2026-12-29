package org.scrctl.android.gui.ui.session

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.session.GsChoice
import org.scrctl.android.gui.session.GsPrompt

@Composable
internal fun SunshineDialog(prompt: GsPrompt, connection: Connection, onDismiss: () -> Unit) {
    val cancel: @Composable () -> Unit = {
        TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
    }
    when (prompt) {
        is GsPrompt.Pin -> AlertDialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            title = { Text(stringResource(R.string.sunshine_pair)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.sunshine_enter_pin, connection.host))
                    Text(
                        prompt.digits, Modifier.align(Alignment.CenterHorizontally),
                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.displayMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = cancel,
        )
        is GsPrompt.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.sunshine_name)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(connection.address, style = MaterialTheme.typography.labelLarge)
                    Text(prompt.reason)
                    if (prompt.canPairAgain) PairAgain { prompt.choice.complete(GsChoice.PairAgain) }
                }
            },
            confirmButton = {
                TextButton(onClick = { prompt.choice.complete(GsChoice.Retry) }) {
                    Text(stringResource(R.string.settings_update_retry))
                }
            },
            dismissButton = cancel,
        )
        is GsPrompt.Apps -> AlertDialog(
            onDismissRequest = onDismiss,
            title = {
                Text(stringResource(R.string.sunshine_apps, prompt.name.ifBlank { connection.host }),
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            },
            text = { SunshineAppsList(prompt, connection) },
            confirmButton = {
                TextButton(onClick = { prompt.choice.complete(GsChoice.Retry) }) {
                    Text(stringResource(R.string.sunshine_refresh))
                }
            },
            dismissButton = cancel,
        )
    }
}

@Composable
private fun PairAgain(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(stringResource(R.string.sunshine_pair_again)) }
}

@Composable
private fun SunshineAppsList(prompt: GsPrompt.Apps, connection: Connection) {
    var hevc by remember(prompt) { mutableStateOf(prompt.preferHevc) }
    val apps = prompt.apps
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
        item {
            Text(connection.address, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(
                stringResource(when {
                    apps.choices.isEmpty() -> R.string.sunshine_no_apps
                    apps.running != 0u -> R.string.sunshine_running
                    else -> R.string.sunshine_choose
                }),
                Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall,
            )
            if (prompt.hevcAvailable || connection.sunshineHevc) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                        value = hevc, role = Role.Switch, enabled = prompt.hevcAvailable, onValueChange = { hevc = it },
                    ), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(if (prompt.hevcAvailable) R.string.sunshine_hevc else R.string.sunshine_avc_only),
                        Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                    )
                    Switch(checked = hevc, enabled = prompt.hevcAvailable, onCheckedChange = null)
                }
            }
        }
        items(apps.choices, key = { it.id.toLong() }) { app ->
            val enabled = apps.selectable(app.id)
            val title = app.title.ifBlank { stringResource(R.string.sunshine_app_id, app.id.toString()) }
            Row(
                Modifier.fillMaxWidth()
                    .clickable(enabled = enabled, role = Role.Button) {
                        prompt.choice.complete(GsChoice.Start(app.id, hevc))
                    }
                    .heightIn(min = 52.dp)
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (enabled) Icon(Icons.Default.PlayArrow, null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    if (apps.running == app.id) stringResource(R.string.sunshine_resume, title) else title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                    maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        item { PairAgain { prompt.choice.complete(GsChoice.PairAgain) } }
    }
}
