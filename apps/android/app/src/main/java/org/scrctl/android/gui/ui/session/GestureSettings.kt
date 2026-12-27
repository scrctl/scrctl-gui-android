package org.scrctl.android.gui.ui.session

import androidx.core.content.edit
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.scrctl.android.gui.R

// Both the settings page and all session windows observe the same app preferences.
@Composable
internal fun rememberGestureSettings(): MutableState<GestureSettings> {
    val context = LocalContext.current.applicationContext
    val prefs = remember(context) { context.getSharedPreferences("hp_scroll", Context.MODE_PRIVATE) }
    fun read() = GestureSettings(
        speed = GestureSpeed.entries.find { it.name == prefs.getString("speed", null) } ?: GestureSpeed.Normal,
        accelerate = prefs.getBoolean("accelerate", true),
        pointer = GestureSpeed.entries.find { it.name == prefs.getString("pointer", null) } ?: GestureSpeed.Normal,
        pointerAccelerate = prefs.getBoolean("pointerAccelerate", false),
    )
    val state = remember(prefs) { mutableStateOf(read()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> state.value = read() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        state.value = read()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return remember(prefs) {
        object : MutableState<GestureSettings> by state {
            override var value: GestureSettings
                get() = state.value
                set(next) {
                    prefs.edit {
                        putString("speed", next.speed.name)
                        putBoolean("accelerate", next.accelerate)
                        putString("pointer", next.pointer.name)
                        putBoolean("pointerAccelerate", next.pointerAccelerate)
                    }
                }
        }
    }
}

@Composable
internal fun GestureControls(settings: GestureSettings, onChange: (GestureSettings) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SpeedControl(R.string.gesture_pointer, settings.pointer, settings.pointerAccelerate,
            { onChange(settings.copy(pointer = it)) }, { onChange(settings.copy(pointerAccelerate = it)) })
        HorizontalDivider()
        SpeedControl(R.string.hp_scroll, settings.speed, settings.accelerate,
            { onChange(settings.copy(speed = it)) }, { onChange(settings.copy(accelerate = it)) })
        Text(stringResource(R.string.gesture_scope), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SpeedControl(title: Int, speed: GestureSpeed, accelerated: Boolean,
                         select: (GestureSpeed) -> Unit, accelerate: (Boolean) -> Unit) {
    Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        GestureSpeed.entries.forEachIndexed { index, choice ->
            SegmentedButton(
                selected = choice == speed,
                onClick = { select(choice) },
                shape = SegmentedButtonDefaults.itemShape(index, GestureSpeed.entries.size),
            ) {
                Text(stringResource(when (choice) {
                    GestureSpeed.Slow -> R.string.hp_scroll_slow
                    GestureSpeed.Normal -> R.string.hp_scroll_normal
                    GestureSpeed.Fast -> R.string.hp_scroll_fast
                }))
            }
        }
    }
    Row(Modifier.fillMaxWidth().toggleable(accelerated, role = Role.Switch, onValueChange = accelerate),
        verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.hp_scroll_accelerate), Modifier.weight(1f))
        Switch(checked = accelerated, onCheckedChange = null)
    }
}
