package org.scrctl.android.gui.ui.session

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.scrctl.android.gui.R
import org.scrctl.android.gui.session.RemoteSession

internal fun resolutionDisabledReason(
    connected: Boolean,
    observing: Boolean,
    spice: Boolean,
    supported: Boolean,
    appleRemote: Boolean,
    displayCount: Int,
): Int? = when {
    !connected -> R.string.resolution_offline
    observing -> R.string.resolution_observing
    supported -> null
    spice -> R.string.resolution_spice
    appleRemote -> R.string.resolution_apple
    displayCount > 1 -> R.string.resolution_multiple
    else -> R.string.resolution_unknown
}

internal class RemoteResolutionState {
    var visible by mutableStateOf(false)
    var automatic by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var requested by mutableStateOf<IntSize?>(null)

    fun choose(size: IntSize? = null, follow: Boolean = false) {
        visible = false
        automatic = follow
        requested = size
    }
}

private val presets = listOf(IntSize(1280, 720), IntSize(1920, 1080), IntSize(2560, 1440), IntSize(3840, 2160))

internal fun validDesktopSize(w: Int, h: Int) =
    w in 320..8192 && h in 200..8192 && w * h <= 16_777_216

@Composable
internal fun RemoteResolutionControl(
    session: RemoteSession,
    state: RemoteResolutionState,
    enabled: Boolean,
    active: Boolean,
    window: IntSize,
    current: IntSize,
    onUnconfirmed: suspend () -> Unit,
) {
    val notices = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(enabled, active, state.automatic, window, state.busy, state.visible) {
        if (!enabled) state.choose()
        if (enabled && active && state.automatic && !state.busy && !state.visible &&
            window.width > 0 && window.height > 0) {
            delay(450)
            val target = IntSize(window.width.coerceIn(320, 4096), window.height.coerceIn(200, 4096))
            if (target != current) state.requested = target
        }
    }
    // A viewport change can restart the debounce, never the in-flight request.
    LaunchedEffect(session, enabled, state.requested) {
        val target = state.requested ?: return@LaunchedEffect
        if (!enabled) return@LaunchedEffect
        state.busy = true
        val accepted = try {
            target == current || session.setDesktopSize(target.width, target.height)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        } finally {
            state.busy = false
        }
        state.requested = null
        if (!accepted) {
            state.automatic = false
            notices.launch { onUnconfirmed() }
        }
    }
    if (enabled && state.visible) RemoteResolutionDialog(state, current)
}

@Composable
private fun RemoteResolutionDialog(state: RemoteResolutionState, current: IntSize) {
    var custom by remember { mutableStateOf(false) }
    var width by remember { mutableStateOf(current.width.toString()) }
    var height by remember { mutableStateOf(current.height.toString()) }
    val w = width.toIntOrNull() ?: 0
    val h = height.toIntOrNull() ?: 0
    AlertDialog(
        onDismissRequest = { state.visible = false },
        title = { Text(stringResource(R.string.remote_resolution)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (custom) {
                    Text(stringResource(R.string.resolution_limits))
                    OutlinedTextField(width, { width = it }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        label = { Text(stringResource(R.string.resolution_width)) })
                    OutlinedTextField(height, { height = it }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        label = { Text(stringResource(R.string.resolution_height)) })
                } else {
                    Text("${current.width} × ${current.height}")
                    TextButton({ state.choose() }, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.resolution_keep))
                    }
                    TextButton({ state.choose(follow = true) }, Modifier.fillMaxWidth()) {
                        Text((if (state.automatic) "✓ " else "") + stringResource(R.string.resolution_auto))
                    }
                    presets.forEach { size ->
                        TextButton({ state.choose(size) }, Modifier.fillMaxWidth()) {
                            Text("${size.width} × ${size.height}")
                        }
                    }
                    TextButton({ custom = true }, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.resolution_custom))
                    }
                }
            }
        },
        confirmButton = {
            if (custom) TextButton(
                onClick = { state.choose(IntSize(w, h)) },
                enabled = validDesktopSize(w, h),
            ) { Text(stringResource(R.string.resolution_apply)) }
        },
        dismissButton = {
            TextButton(onClick = { state.visible = false }) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}
