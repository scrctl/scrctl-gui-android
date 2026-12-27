package org.scrctl.android.gui.ui.session

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.scrctl.android.gui.R
import org.scrctl.android.gui.session.KeyboardInput

/** Ephemeral, deliberately neither saveable nor a data class with a text-bearing toString. */
internal class KeyboardPreview(val initialText: String, val target: KeyboardInput, val spice: Boolean) {
    var sending by mutableStateOf<Job?>(null)
}

@Composable
internal fun KeyboardTypingDialog(preview: KeyboardPreview, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var text by remember(preview) { mutableStateOf(preview.initialText) }
    var failed by remember(preview) { mutableStateOf(false) }
    val inspected = text
    val issue = remember(inspected) { typingIssue(inspected) }
    val unsupported = preview.spice && !supportsSpiceKeys(inspected)
    val warning = text.any { it == '\r' || it == '\n' || it == '\t' }
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(R.string.session_clipboard_type)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.session_type_hint), style = MaterialTheme.typography.bodySmall)
                if (warning) {
                    Text(stringResource(R.string.session_type_warning), color = MaterialTheme.colorScheme.error)
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    readOnly = preview.sending != null || failed,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                    isError = unsupported || issue == TypingIssue.TooLong || issue == TypingIssue.InvalidCharacter,
                    minLines = 2,
                    maxLines = 5,
                )
                when {
                    failed -> Text(stringResource(R.string.session_type_failed), color = MaterialTheme.colorScheme.error)
                    issue == TypingIssue.TooLong -> Text(
                        pluralStringResource(R.plurals.session_type_too_long, TYPING_LIMIT, TYPING_LIMIT),
                        color = MaterialTheme.colorScheme.error,
                    )
                    unsupported -> Text(stringResource(R.string.spice_keyboard_unsupported), color = MaterialTheme.colorScheme.error)
                    issue == TypingIssue.InvalidCharacter -> Text(
                        stringResource(R.string.session_type_invalid),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = issue == null && !unsupported && preview.sending == null && !failed,
                onClick = {
                    if (preview.sending == null && !failed && !unsupported && issue == null && inspected == text) {
                        preview.sending = scope.launch {
                            if (typeKeyboardText(inspected, preview.target)) onDismiss()
                            else failed = true
                        }
                    }
                },
            ) {
                Text(stringResource(if (preview.sending != null && !failed) R.string.session_typing else R.string.session_type))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.editor_cancel)) }
        },
    )
}
