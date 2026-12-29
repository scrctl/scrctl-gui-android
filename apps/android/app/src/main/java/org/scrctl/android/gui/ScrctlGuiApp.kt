package org.scrctl.android.gui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.ThemeMode
import org.scrctl.android.gui.ios.rememberIphoneIntegration
import org.scrctl.android.gui.data.NearbyDevice
import org.scrctl.android.gui.ui.editor.ConnectionEditorScreen
import org.scrctl.android.gui.ui.library.LibraryScreen
import org.scrctl.android.gui.ui.session.SessionScreen
import org.scrctl.android.gui.ui.settings.SettingsScreen
import org.scrctl.android.gui.ui.sshkeys.SshKeysScreen
import org.scrctl.android.gui.ui.theme.ScrctlGuiTheme

@Composable
fun ScrctlGuiApp(viewModel: MainViewModel = viewModel()) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val route by viewModel.route.collectAsStateWithLifecycle()
    val connections by viewModel.connections.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val nearby by viewModel.nearby.collectAsStateWithLifecycle()
    val sshKeys by viewModel.sshKeys.collectAsStateWithLifecycle()

    val darkTheme = when (settings.themeMode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }

    val context = LocalContext.current
    val libraryState = rememberSaveableStateHolder()
    val iphone = rememberIphoneIntegration(settings.discoverNearby && route == Route.Library, settings.toolbarItems)
    val nearbyDevices = (nearby.map { NearbyDevice.Vnc(it) } + iphone?.discovery?.devices.orEmpty())
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    ScrctlGuiTheme(darkTheme = darkTheme) {
        Surface(modifier = Modifier.fillMaxSize()) {
            BackHandler(enabled = route != Route.Library) {
                viewModel.back()
            }

            when (val current = route) {
                Route.Library -> libraryState.SaveableStateProvider("library") {
                    LibraryScreen(
                        connections = connections,
                        previews = viewModel.previews,
                        onDeleteConnection = viewModel::deleteConnection,
                        groups = groups,
                        nearby = nearbyDevices,
                        iphone = iphone,
                        discoverNearby = settings.discoverNearby,
                        sort = settings.librarySort,
                        onSortChange = viewModel::setLibrarySort,
                        onAddGroup = viewModel::addGroup,
                        onRenameGroup = viewModel::renameGroup,
                        onDeleteGroup = viewModel::deleteGroup,
                        onMoveConnection = viewModel::moveConnection,
                        onOpenConnection = { viewModel.navigate(Route.Session(it.id)) },
                        onConnectAsGuest = { viewModel.navigate(Route.Session(it.id, asGuest = true)) },
                        onObserveConnection = {
                            viewModel.navigate(Route.Session(it.id, observeOnly = true))
                        },
                        onOpenInNewWindow = { connection ->
                            val intent = Intent(context, SessionWindowActivity::class.java)
                                .putExtra(SessionWindowActivity.EXTRA_CONNECTION_ID, connection.id)
                                .addFlags(
                                    Intent.FLAG_ACTIVITY_NEW_TASK or
                                        Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK,
                                )
                            context.startActivity(intent)
                        },
                        onAddConnection = { viewModel.navigate(Route.Editor(connectionId = null)) },
                        onEditConnection = { viewModel.navigate(Route.Editor(it.id)) },
                        onCloneConnection = { source ->
                            val name = context.getString(R.string.library_copy_name, source.name.ifBlank { source.host })
                            viewModel.saveConnection(source.duplicate(name))
                        },
                        onOpenSettings = { viewModel.navigate(Route.Settings) },
                        onQuickEndpoint = { viewModel.openEndpoint(it) },
                        onQuickConnect = viewModel::quickConnect,
                        onConnectNearbyAsGuest = { server ->
                            viewModel.openEndpoint(
                                Connection(name = server.name, host = server.host, port = server.port),
                                nearby = true,
                                asGuest = true,
                            )
                        },
                        onOpenNearby = { device ->
                            when (device) {
                                is NearbyDevice.Vnc -> with(device.server) {
                                    viewModel.openEndpoint(Connection(name = name, host = host, port = port), nearby = true)
                                }
                                is NearbyDevice.Iphone -> viewModel.navigate(Route.IphoneSession(device))
                            }
                        },
                    )
                }

                is Route.IphoneSession -> iphone?.session?.invoke(current.device, viewModel::back)

                Route.Settings -> SettingsScreen(
                    settings = settings,
                    sshKeys = sshKeys,
                    onThemeModeChange = viewModel::setThemeMode,
                    onToolbarItemsChange = viewModel::setToolbarItems,
                    onDiscoverNearbyChange = viewModel::setDiscoverNearby,
                    onShowSessionPreviewsChange = viewModel::setShowSessionPreviews,
                    onShowRemoteCursorChange = viewModel::setShowRemoteCursor,
                    onFrameRendererChange = viewModel::setFrameRenderer,
                    updateChannel = settings.updateChannel,
                    onUpdateChannelChange = viewModel::setUpdateChannel,
                    onManageSshKeys = { viewModel.navigate(Route.SshKeys) },
                    onBack = viewModel::back,
                )

                Route.SshKeys -> SshKeysScreen(
                    keys = sshKeys,
                    onGenerate = viewModel::generateSshKey,
                    onImport = viewModel::importSshKey,
                    onDelete = viewModel::deleteSshKey,
                    onBack = viewModel::back,
                )

                is Route.Editor -> ConnectionEditorScreen(
                    connection = current.connectionId?.let(viewModel::connection),
                    initialDraft = current.draft,
                    sshKeys = sshKeys,
                    groups = groups,
                    onSave = {
                        viewModel.saveConnection(it)
                        if (current.draft != null) {
                            viewModel.navigate(Route.Session(it.id))
                        } else {
                            viewModel.back()
                        }
                    },
                    onCancel = viewModel::back,
                )

                is Route.Session -> {
                    val connection = connections.firstOrNull { it.id == current.connectionId } ?: current.nearby
                    if (connection == null) {
                        LaunchedEffect(Unit) { viewModel.back() }
                    } else {
                        var quality by remember(connection.id) { mutableStateOf(connection.quality) }
                        SessionScreen(
                            connection = connection,
                            sshKey = viewModel.sshKey(connection.ssh?.keyId),
                            quality = quality,
                            frameRenderer = settings.frameRenderer,
                            observeOnly = current.observeOnly,
                            asGuest = current.asGuest,
                            initialPointerMode = viewModel.cursorMode(connection),
                            onObserveModeSelected = { viewModel.rememberObserveMode(connection.id, it) },
                            onPointerModeChanged = { viewModel.setCursorMode(connection, it) },
                            onQualityChange = {
                                quality = it
                                viewModel.setConnectionQuality(connection.id, it)
                            },
                            onFrameUpdatePolicyChange = { viewModel.setConnectionFrameUpdatePolicy(connection.id, it) },
                            onRemember = viewModel::rememberLogin,
                            onPreferredDisplayChange = { viewModel.setPreferredDisplay(connection.id, it) },
                            onConnected = { viewModel.markConnected(connection.id) },
                            onExit = viewModel::back,
                        )
                    }
                }
            }
        }
    }
}
