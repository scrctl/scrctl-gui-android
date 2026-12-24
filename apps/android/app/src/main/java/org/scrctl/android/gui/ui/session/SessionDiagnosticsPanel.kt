package org.scrctl.android.gui.ui.session

import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import org.scrctl.android.gui.session.UniFfiRemoteSession

private data class DiagnosticsSample(
    val seconds: Double? = null,
    val received: Double? = null,
    val published: Double? = null,
    val pendingBytes: Long? = null,
    val bytesPerSecond: Double? = null,
    val submitted: Double? = null,
    val intervals: SubmissionIntervals.Window? = null,
    val missedSamples: Double? = null,
    val replaced: Double? = null,
    val coalesced: Double? = null,
    val livePauseCount: Long? = null,
    val livePaused: Boolean = false,
    val encodings: List<String>? = null,
    val hardwareDecoded: Boolean? = null,
)

@Composable
internal fun SessionDiagnosticsPanel(
    session: RemoteSession,
    meter: FrameSubmissionMeter?,
    modifier: Modifier = Modifier,
) {
    var sample by remember(session) { mutableStateOf(DiagnosticsSample()) }
    val format = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 } }
    LaunchedEffect(session, meter) {
        session.setFrameDiagnosticsEnabled(true)
        var previous = session.frameDiagnostics()
        val vulkan = (session as? UniFfiRemoteSession)?.vulkanSubmission
        var previousSubmission = meter?.takeSnapshot()?.takeIf { vulkan?.value == null }
        var previousTime = SystemClock.elapsedRealtime()
        try {
            while (isActive) {
                delay(1_000)
                val now = SystemClock.elapsedRealtime()
                val current = session.frameDiagnostics()
                val hardware = vulkan?.value
                val submission = meter?.takeSnapshot()?.takeIf { hardware == null }
                val seconds = (now - previousTime) / 1000.0
                fun rate(value: Long?, base: Long?): Double? =
                    if (value != null && base != null && value >= base && seconds > 0) (value - base) / seconds
                    else null
                sample = DiagnosticsSample(
                    seconds = seconds,
                    received = rate(current?.received, previous?.received),
                    published = rate(current?.published, previous?.published),
                    submitted = if (submission != null && previousSubmission != null &&
                        (submission.measured > previousSubmission.measured ||
                            (submission.measured > 0 && submission.unmeasured == previousSubmission.unmeasured))
                    ) rate(submission.distinct, previousSubmission.distinct) else null,
                    intervals = submission?.intervals,
                    missedSamples = rate(submission?.unmeasured, previousSubmission?.unmeasured),
                    replaced = rate(submission?.replaced, previousSubmission?.replaced),
                    pendingBytes = current?.pendingTcpBytes,
                    bytesPerSecond = rate(current?.receivedBytes, previous?.receivedBytes),
                    coalesced = rate(current?.coalescedUpdates, previous?.coalescedUpdates),
                    // Core counts pauses for the whole connection, even while this panel is closed.
                    livePauseCount = current?.livePauseCount,
                    livePaused = current?.livePaused == true,
                    encodings = current?.recentPixelEncodings,
                    hardwareDecoded = hardware?.hardwareDecoded,
                )
                previous = current
                previousSubmission = submission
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
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 7.dp)) {
            Text(stringResource(R.string.session_debug_info), style = MaterialTheme.typography.labelMedium)
            DiagnosticLine(R.string.session_debug_queue, sample.pendingBytes?.let { byteSize(it.toDouble(), format) } ?: unknown)
            val drainMillis = queueDrainMillis(sample.pendingBytes, sample.bytesPerSecond)
            DiagnosticLine(R.string.session_debug_queue_drain, drainMillis?.let(format::format) ?: unknown)
            if (sample.livePaused) {
                Text(
                    stringResource(R.string.session_debug_live_draining),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            DiagnosticLine(R.string.session_debug_live_pauses, sample.livePauseCount?.let(format::format) ?: unknown)

            Text(
                stringResource(R.string.session_debug_window, sample.seconds?.let(format::format) ?: unknown),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
            DiagnosticLine(R.string.session_debug_long_intervals, sample.intervals?.longCount?.let(format::format) ?: unknown)
            DiagnosticLine(R.string.session_debug_max_interval, sample.intervals?.maxMillis?.let(format::format) ?: unknown)
            DiagnosticLine(R.string.session_debug_presented, sample.submitted?.let(format::format) ?: unknown)
            sample.missedSamples?.takeIf { it > 0 }?.let {
                DiagnosticLine(R.string.session_debug_missed_samples, format.format(it))
            }

            Text(
                stringResource(R.string.session_debug_rates),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
            DiagnosticLine(R.string.session_debug_throughput, sample.bytesPerSecond?.let { "${byteSize(it, format)}/s" } ?: unknown)
            DiagnosticLine(R.string.session_debug_received, sample.received?.let(format::format) ?: unknown)
            DiagnosticLine(R.string.session_debug_published, sample.published?.let(format::format) ?: unknown)
            DiagnosticLine(R.string.session_debug_coalesced, sample.coalesced?.let(format::format) ?: unknown)
            DiagnosticLine(R.string.session_debug_replaced, sample.replaced?.let(format::format) ?: unknown)
            val encodingNames = sample.encodings?.let {
                if (it.isEmpty()) stringResource(R.string.session_debug_no_pixels) else it.joinToString(", ")
            }
            DiagnosticLine(R.string.session_debug_pixel_encoding, encodingNames ?: unknown)
            val renderer = when (sample.hardwareDecoded) {
                true -> R.string.session_debug_vulkan_decode
                false -> R.string.session_debug_vulkan_render
                null -> R.string.settings_frame_renderer_software
            }
            DiagnosticLine(R.string.settings_frame_renderer, stringResource(renderer))
        }
    }
}

private fun byteSize(bytes: Double, format: NumberFormat): String = when {
    bytes >= 1_000_000_000 -> "${format.format(bytes / 1_000_000_000.0)} GB"
    bytes >= 1_000_000 -> "${format.format(bytes / 1_000_000.0)} MB"
    bytes >= 1_000 -> "${format.format(bytes / 1_000.0)} KB"
    else -> "${format.format(bytes)} B"
}

@Composable
private fun DiagnosticLine(label: Int, value: String) {
    Text("${stringResource(label)}  ${value}", style = MaterialTheme.typography.labelSmall)
}

internal fun trafficRate(current: Long, before: Long?, elapsed: Long): Long? {
    if (before == null || current < before || elapsed <= 0) return null
    return ((current - before) * 1000.0 / elapsed).toLong()
}

@Composable
internal fun TrafficPanel(owner: Any, local: Boolean, modifier: Modifier, read: () -> Pair<Long, Long>?) {
    val format = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 } }
    fun size(value: Long?): String {
        if (value == null) return "—"
        val units = listOf("B", "KiB", "MiB", "GiB", "TiB")
        var n = value.toDouble()
        var i = 0
        while (n >= 1024 && i < units.lastIndex) { n /= 1024; i++ }
        return format.format(n) + " " + units[i]
    }
    var lines by remember(owner) { mutableStateOf("") }
    val reported = stringResource(R.string.hp_reported)
    val incoming = stringResource(R.string.hp_rx)
    LaunchedEffect(owner, reported, incoming) {
        var last: Pair<Long, Long>? = null
        var then = 0L
        while (isActive) {
            val now = SystemClock.elapsedRealtime()
            val totals = runCatching { read() }.getOrNull()
            fun line(arrow: String, value: Long, old: Long?) =
                "$arrow ${size(trafficRate(value, old, now - then))}/s   Σ ${size(value)}"
            lines = if (totals == null) "" else line("↓", totals.first, last?.first) +
                "\n" + line("↑", totals.second, last?.second)
            if (totals != null && owner is org.scrctl.android.gui.session.HpRemoteSession) {
                val rate = owner.reportedKbps()?.takeIf { it > 0 }?.let { format.format(it / 1000.0) } ?: "—"
                val rx = trafficRate(totals.first, last?.first, now - then)?.let { format.format(it / 125000.0) } ?: "—"
                lines += "\n$reported $rate Mb/s  $incoming $rx Mb/s"
            }
            last = totals
            then = now
            delay(1000)
        }
    }
    if (lines.isNotEmpty()) Surface(modifier = modifier, shape = RoundedCornerShape(10.dp),
        color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.72f),
        contentColor = androidx.compose.ui.graphics.Color.White) {
        Text((if (local) stringResource(R.string.xdb_local_data) + "\n" else "") + lines,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelSmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
    }
}
