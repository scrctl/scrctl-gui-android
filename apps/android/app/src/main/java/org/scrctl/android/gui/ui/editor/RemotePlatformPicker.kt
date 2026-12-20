package org.scrctl.android.gui.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.RemotePlatform
import org.scrctl.android.gui.data.DisconnectAction

@Composable
private fun RemotePlatform.label(): String = when (this) {
    RemotePlatform.MacOS -> "macOS"
    RemotePlatform.Windows -> "Windows"
    RemotePlatform.Linux -> "Linux"
    RemotePlatform.Unix -> "Unix"
    RemotePlatform.Other -> stringResource(R.string.remote_platform_other)
}

@Composable
internal fun RemotePlatformPicker(selected: RemotePlatform, onSelect: (RemotePlatform) -> Unit) {
    ChoiceRow(stringResource(R.string.editor_system), selected, RemotePlatform.entries, { it.label() }, onSelect = onSelect)
}

@Composable
internal fun DisconnectActionPicker(platform: RemotePlatform, selected: DisconnectAction, onSelect: (DisconnectAction) -> Unit) {
    val actions = DisconnectAction.options(platform)
    ChoiceRow(stringResource(R.string.editor_disconnect), selected.takeIf { it in actions } ?: DisconnectAction.None,
        actions, { stringResource(it.title) }, onSelect = onSelect)
}
