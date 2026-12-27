package org.scrctl.android.gui.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.UpdateChannel
import org.scrctl.android.gui.update.DownloadProgress
import org.scrctl.android.gui.update.InvalidUpdateApk
import org.scrctl.android.gui.update.OlderUpdateApk
import org.scrctl.android.gui.update.UpdateDownloadHttpException
import org.scrctl.android.gui.update.UpdateHttpException
import org.scrctl.android.gui.update.UpdateState
import org.scrctl.android.gui.update.UpdateViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UpdateEntry(
    channel: UpdateChannel,
    onChannelChange: (UpdateChannel) -> Unit,
    versionLabel: String,
    model: UpdateViewModel = viewModel(),
) {
    val state by model.state.collectAsStateWithLifecycle()
    val available = state as? UpdateState.Available
    val progress = available?.progress
    var show by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable { show = true }.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.settings_updates), style = MaterialTheme.typography.bodyLarge)
            Text(
                when {
                    progress != null -> progress.label()
                    available?.apk != null -> stringResource(R.string.settings_update_ready)
                    else -> versionLabel
                },
                Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
        }
        if (progress != null) ProgressBar(progress)
    }
    if (!show) return
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { model.refreshPermission() }
    LaunchedEffect(channel) { model.open(channel) }
    ModalBottomSheet(
        onDismissRequest = { show = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val busy = progress != null || available?.installing == true
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.settings_updates), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                if (available != null && !busy) {
                    IconButton(onClick = { model.check(channel) }) {
                        Icon(Icons.Default.Refresh, stringResource(R.string.settings_check_updates))
                    }
                }
            }
            ChannelPicker(channel, !busy, onChannelChange)
            VersionCard(state, versionLabel)
            if (available != null) {
                ReleaseActions(available, model::cancelDownload, model::downloadOrInstall)
            } else {
                val checking = state == UpdateState.Idle || state == UpdateState.Checking
                Button({ model.check(channel) }, Modifier.fillMaxWidth(), enabled = !checking) {
                    Text(stringResource(when {
                        checking -> R.string.settings_checking_updates
                        state is UpdateState.CheckFailed -> R.string.settings_update_retry
                        else -> R.string.settings_check_updates
                    }))
                }
            }
        }
    }
}

@Composable
private fun channelName(channel: UpdateChannel) = stringResource(when (channel) {
    UpdateChannel.Release -> R.string.settings_channel_release
    UpdateChannel.PreRelease -> R.string.settings_channel_prerelease
    UpdateChannel.Snapshot -> R.string.settings_channel_snapshot
})

@Composable
private fun ChannelPicker(channel: UpdateChannel, enabled: Boolean, select: (UpdateChannel) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.settings_update_channel), Modifier.weight(1f))
        Box {
            FilledTonalButton({ expanded = true }, enabled = enabled) {
                Text(channelName(channel))
                Icon(Icons.Default.ArrowDropDown, null)
            }
            DropdownMenu(expanded, { expanded = false }) {
                UpdateChannel.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(channelName(option)) },
                        leadingIcon = { RadioButton(option == channel, onClick = null) },
                        onClick = { expanded = false; select(option) },
                    )
                }
            }
        }
    }
}

@Composable
private fun VersionCard(state: UpdateState, version: String) {
    val available = state as? UpdateState.Available
    val info = available?.info
    val colors = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.large, color = colors.surfaceContainerHighest) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (info != null) {
                Text(stringResource(R.string.settings_update_available), style = MaterialTheme.typography.labelLarge)
            }
            Text(
                if (info == null) version else if (info.tag.equals("snapshot", true)) info.label else info.version,
                style = MaterialTheme.typography.headlineMedium, color = colors.primary,
            )
            when (state) {
                UpdateState.Idle, UpdateState.Checking -> LinearProgressIndicator(Modifier.fillMaxWidth())
                UpdateState.Current -> Text(stringResource(R.string.settings_up_to_date))
                UpdateState.Empty -> Text(stringResource(R.string.settings_no_releases))
                is UpdateState.CheckFailed -> Text(updateFailureText(state.error, false), color = colors.error)
                is UpdateState.Available -> {
                    Text(stringResource(R.string.settings_update_current, version), color = colors.onSurfaceVariant)
                    when {
                        state.progress != null -> {
                            ProgressBar(state.progress)
                            Text(state.progress.label(), style = MaterialTheme.typography.labelLarge)
                        }
                        state.error != null -> Text(
                            if (state.apk != null) stringResource(R.string.settings_update_install_error)
                            else updateFailureText(state.error, true), color = colors.error,
                        )
                        state.needsPermission -> Text(stringResource(R.string.settings_update_permission))
                        state.apk != null -> Text(stringResource(R.string.settings_update_ready))
                        state.info.downloadUrl == null -> Text(stringResource(R.string.settings_update_no_asset))
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadProgress.label(): String {
    val context = LocalContext.current
    val size = Formatter.formatShortFileSize(context, bytes)
    return if (bytes == 0L) stringResource(R.string.settings_downloading)
    else if (total == null || percent == null) size
    else "$percent% · $size / ${Formatter.formatShortFileSize(context, total)}"
}

@Composable
private fun ProgressBar(progress: DownloadProgress) {
    val modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
    val percent = progress.percent
    if (percent == null) LinearProgressIndicator(modifier)
    else LinearProgressIndicator(progress = { percent / 100f }, modifier = modifier)
}

@Composable
private fun ReleaseActions(state: UpdateState.Available, cancel: () -> Unit, proceed: () -> Unit) {
    val info = state.info
    val downloading = state.progress != null
    if (info.downloadUrl != null) {
        Button(if (downloading) cancel else proceed, Modifier.fillMaxWidth(), enabled = !state.installing) {
            Text(stringResource(when {
                downloading -> R.string.library_cancel
                state.apk != null -> R.string.settings_update_install
                state.error != null -> R.string.settings_update_retry
                else -> R.string.settings_update_download
            }))
        }
    }
    if (info.notes.isNotBlank()) {
        var expanded by rememberSaveable(info.label) { mutableStateOf(false) }
        var clipped by remember(info) { mutableStateOf(false) }
        Column {
            Text(stringResource(R.string.settings_update_notes), style = MaterialTheme.typography.titleMedium)
            Text(
                info.notes.trim(), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!expanded) clipped = it.hasVisualOverflow },
            )
            if (expanded || clipped) {
                TextButton({ expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.settings_update_less else R.string.settings_update_more))
                }
            }
        }
    }
    val context = LocalContext.current
    if (info.pageUrl.startsWith("https://")) {
        OutlinedButton({
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, info.pageUrl.toUri()))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, R.string.settings_update_link_error, Toast.LENGTH_SHORT).show()
            }
        }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.settings_open_release)) }
    }
    Text(stringResource(R.string.settings_update_note), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun updateFailureText(error: Throwable, duringDownload: Boolean): String {
    if (error is OlderUpdateApk) {
        return stringResource(R.string.settings_update_older_apk, error.candidate, error.installed)
    }
    if (error is InvalidUpdateApk) {
        return stringResource(R.string.settings_update_invalid_apk)
    }
    val httpError = error as? UpdateDownloadHttpException
    if (duringDownload && httpError != null) {
        return stringResource(R.string.settings_download_http_error, httpError.statusCode)
    }
    val detail = when (error) {
        is UpdateHttpException ->
            stringResource(R.string.settings_update_http_error, error.statusCode)
        is UpdateDownloadHttpException ->
            stringResource(R.string.settings_download_http_error, error.statusCode)
        else -> error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
    }
    return stringResource(
        if (duringDownload) R.string.settings_download_failed else R.string.settings_update_failed,
        detail,
    )
}
