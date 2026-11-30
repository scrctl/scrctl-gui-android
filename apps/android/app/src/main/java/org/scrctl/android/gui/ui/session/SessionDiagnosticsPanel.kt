package org.scrctl.android.gui.ui.session

import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.scrctl.android.gui.R
import org.scrctl.android.gui.session.RemoteSession

private data class Rates(val received: Double? = null, val published: Double? = null, val pendingBytes: Long? = null)

@Composable
internal fun SessionDiagnosticsPanel(session: RemoteSession, modifier: Modifier = Modifier) {
    var sample by remember(session) { mutableStateOf(Rates()) }
    val format = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 } }
    LaunchedEffect(session) {
        session.setFrameDiagnosticsEnabled(true)
        var previous = session.frameDiagnostics()
        var previousTime = SystemClock.elapsedRealtime()
        try {
            while (isActive) {
                delay(1_000)
                val now = SystemClock.elapsedRealtime()
                val current = session.frameDiagnostics()
                val before = previous
                val seconds = (now - previousTime) / 1000.0
                sample = Rates(
                    received = if (current != null && before != null && current.received >= before.received) (current.received - before.received) / seconds else null,
                    published = if (current != null && before != null && current.published >= before.published) (current.published - before.published) / seconds else null,
                    pendingBytes = current?.pendingTcpBytes,
                )
                previous = current
                previousTime = now
            }
        } finally {
            session.setFrameDiagnosticsEnabled(false)
        }
    }

    val unknown = stringResource(R.string.session_debug_unknown)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.93f),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Text(stringResource(R.string.session_debug_info), style = MaterialTheme.typography.labelMedium)
            DiagnosticLine(R.string.session_debug_received, sample.received?.let(format::format) ?: unknown)
            DiagnosticLine(R.string.session_debug_published, sample.published?.let(format::format) ?: unknown)
            DiagnosticLine(R.string.session_debug_presented, unknown)
            DiagnosticLine(R.string.session_debug_queue, sample.pendingBytes?.let { queueSize(it, format) } ?: unknown)
            DiagnosticLine(R.string.session_debug_replaced, unknown)
        }
    }
}

private fun queueSize(bytes: Long, format: NumberFormat): String = when {
    bytes >= 1_000_000_000 -> "${format.format(bytes / 1_000_000_000.0)} GB"
    bytes >= 1_000_000 -> "${format.format(bytes / 1_000_000.0)} MB"
    bytes >= 1_000 -> "${format.format(bytes / 1_000.0)} KB"
    else -> "${format.format(bytes)} B"
}

@Composable
private fun DiagnosticLine(label: Int, value: String) {
    Text("${stringResource(label)}  ${value}", style = MaterialTheme.typography.labelSmall)
}
