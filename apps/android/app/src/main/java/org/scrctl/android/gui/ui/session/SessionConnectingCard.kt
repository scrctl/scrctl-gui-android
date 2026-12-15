package org.scrctl.android.gui.ui.session

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.scrctl.android.gui.R

internal val SessionConnectionProgress.Stage.titleRes: Int
    get() = when (this) {
        SessionConnectionProgress.Stage.Connecting -> R.string.session_status_connecting
        SessionConnectionProgress.Stage.RequestingPermission -> R.string.session_mac_permission_pending
        SessionConnectionProgress.Stage.FirstFrame -> R.string.session_waiting_title
    }

@Composable
internal fun SessionConnectingCard(
    wait: SessionConnectionProgress.Wait,
    endpoint: String,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var elapsed by remember(wait) { mutableLongStateOf(wait.seconds(SystemClock.elapsedRealtime())) }
    LaunchedEffect(wait) {
        while (isActive) {
            delay(1_000)
            elapsed = wait.seconds(SystemClock.elapsedRealtime())
        }
    }
    Surface(
        modifier = modifier.padding(16.dp).widthIn(max = 320.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Leave Cancel reachable in landscape and with large accessibility fonts.
            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                Text(
                    stringResource(wait.stage.titleRes),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                Text(
                    stringResource(R.string.session_stage_elapsed, elapsed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    endpoint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                if (wait.stage == SessionConnectionProgress.Stage.RequestingPermission) {
                    Text(
                        stringResource(R.string.session_mac_permission_approve),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            OutlinedButton(onClick = onCancel) {
                Text(stringResource(R.string.library_cancel))
            }
        }
    }
}
