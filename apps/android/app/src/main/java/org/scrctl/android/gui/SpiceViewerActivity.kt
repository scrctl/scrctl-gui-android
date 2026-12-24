package org.scrctl.android.gui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.ConnectionProtocol
import org.scrctl.android.gui.data.SessionPointerMode
import org.scrctl.android.gui.data.SettingsStore
import org.scrctl.android.gui.data.ThemeMode
import org.scrctl.android.gui.ui.session.SessionScreen
import org.scrctl.android.gui.ui.theme.ScrctlGuiTheme
import uniffi.rfb_ffi.SpiceViewerFile

/** A .vv session never enters the library, saved state or recent tasks. */
class SpiceViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                val clip = intent.clipData
                if (clip != null && clip.itemCount > 1) null
                else IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: clip?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.uri
                    ?: intent.data
            }
            else -> null
        }
        if (uri?.scheme != "content" ||
            intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0 ||
            uri.authority?.startsWith(packageName) == true
        ) {
            finish()
            return
        }
        enableEdgeToEdge()
        setContent {
            val settings = remember { SettingsStore(applicationContext).load() }
            var viewer by remember { mutableStateOf<SpiceViewerFile?>(null) }
            var failed by remember { mutableStateOf(false) }
            var confirmed by remember { mutableStateOf(false) }
            LaunchedEffect(uri) {
                try {
                    viewer = withContext(Dispatchers.IO) {
                        // Document providers often use an opaque ID as the last path segment.
                        val name = contentResolver.query(
                            uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null,
                        )?.use { cursor ->
                            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
                        }
                        require(isSpiceViewerDocument(name, uri.lastPathSegment))
                        val data = contentResolver.openInputStream(uri)?.use { stream ->
                            val buffer = ByteArray(256 * 1024 + 1)
                            try {
                                var offset = 0
                                while (offset < buffer.size) {
                                    val n = stream.read(buffer, offset, buffer.size - offset)
                                    if (n < 0) break
                                    require(n > 0)
                                    offset += n
                                }
                                require(offset < buffer.size)
                                buffer.copyOf(offset)
                            } finally {
                                buffer.fill(0)
                            }
                        } ?: error("Unreadable file")
                        try {
                            SpiceViewerFile.parse(data)
                        } finally {
                            data.fill(0)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed = true
                }
            }
            val dark = when (settings.themeMode) {
                ThemeMode.System -> isSystemInDarkTheme()
                ThemeMode.Light -> false
                ThemeMode.Dark -> true
            }
            ScrctlGuiTheme(darkTheme = dark) {
                Surface(Modifier.fillMaxSize()) {
                    val file = viewer
                    if (failed) {
                        AlertDialog(
                            onDismissRequest = { finish() },
                            text = { Text(stringResource(R.string.spice_file_invalid)) },
                            confirmButton = { TextButton(onClick = { finish() }) { Text(stringResource(android.R.string.ok)) } },
                        )
                    } else if (file != null) {
                        DisposableEffect(file) { onDispose { file.close() } }
                        val connection = remember(file) {
                            Connection(
                                name = if (file.proxied()) "Proxmox SPICE" else "SPICE",
                                host = file.address(), port = file.port().toInt(),
                                protocol = ConnectionProtocol.SpiceTls, sharedClipboard = false,
                                rememberSelectedDisplay = false,
                            )
                        }
                        if (!confirmed) {
                            AlertDialog(
                                onDismissRequest = { finish() },
                                title = { Text(connection.name) },
                                text = { Text(stringResource(R.string.spice_file_confirm, connection.address)) },
                                confirmButton = {
                                    TextButton(onClick = { confirmed = true }) {
                                        Text(stringResource(R.string.library_quick_connect_action))
                                    }
                                },
                                dismissButton = {
                                    TextButton(onClick = { finish() }) { Text(stringResource(android.R.string.cancel)) }
                                },
                            )
                        } else {
                            SessionScreen(
                                connection = connection, sshKey = null, quality = connection.quality,
                                frameRenderer = settings.frameRenderer, viewer = file,
                                initialPointerMode = SessionPointerMode.Trackpad,
                                onObserveModeSelected = {}, onPointerModeChanged = {}, onQualityChange = {}, onFrameUpdatePolicyChange = {},
                                onRemember = { false }, onPreferredDisplayChange = {}, onConnected = {},
                                onExit = { finish() },
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun isSpiceViewerDocument(displayName: String?, pathName: String?): Boolean {
    val name = displayName?.takeIf { it.isNotBlank() } ?: pathName ?: return false
    return name.length > 3 && name.endsWith(".vv", ignoreCase = true)
}
