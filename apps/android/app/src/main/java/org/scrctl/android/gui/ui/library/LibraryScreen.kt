package org.scrctl.android.gui.ui.library

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.res.pluralStringResource
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import org.scrctl.android.gui.SpiceViewerActivity
import android.graphics.BitmapFactory
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import org.scrctl.android.gui.ui.editor.ProtocolPicker
import org.scrctl.android.gui.ui.editor.HpBandwidthPicker
import org.scrctl.android.gui.ui.editor.ResolutionPicker
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Monitor
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhoneIphone
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.ConnectionProtocol
import org.scrctl.android.gui.data.ConnectionStore
import org.scrctl.android.gui.data.accepts
import org.scrctl.android.gui.ui.editor.TunnelPicker
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.ConnectionGroup
import org.scrctl.android.gui.data.ConnectionPreviewStore
import org.scrctl.android.gui.data.LibrarySortOrder
import org.scrctl.android.gui.data.NearbyDevice
import org.scrctl.android.gui.data.NearbyServer
import org.scrctl.android.gui.data.RemotePlatform
import org.scrctl.android.gui.data.sortedForLibrary
import org.scrctl.android.gui.ios.IphoneIntegration
import org.scrctl.android.gui.ui.theme.ThemedSystemBarIcons
import org.scrctl.android.gui.ui.theme.autoAccent
import org.scrctl.android.gui.ui.theme.gradient
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class LibraryView(@StringRes val labelRes: Int) {
    Grid(R.string.library_view_grid),
    List(R.string.library_view_list),
}

private enum class LibraryTab(@StringRes val labelRes: Int) {
    Nearby(R.string.library_tab_nearby),
    Library(R.string.library_tab_library),
}

@StringRes
private fun LibrarySortOrder.labelRes(): Int = when (this) {
    LibrarySortOrder.Manual -> R.string.library_sort_manual
    LibrarySortOrder.Az -> R.string.library_sort_az
    LibrarySortOrder.Za -> R.string.library_sort_za
    LibrarySortOrder.Recent -> R.string.library_sort_recent
}

private sealed interface GroupDialog {
    data object Create : GroupDialog

    data class Rename(val group: ConnectionGroup) : GroupDialog
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryScreen(
    connections: List<Connection>,
    previews: ConnectionPreviewStore,
    onDeleteConnection: (String) -> Boolean,
    groups: List<ConnectionGroup>,
    nearby: List<NearbyDevice>,
    iphone: IphoneIntegration?,
    discoverNearby: Boolean,
    sort: LibrarySortOrder,
    onSortChange: (LibrarySortOrder) -> Unit,
    onAddGroup: (String) -> Unit,
    onRenameGroup: (id: String, name: String) -> Unit,
    onDeleteGroup: (id: String) -> Unit,
    onMoveConnection: (id: String, offset: Int, orderedIds: List<String>) -> Unit,
    onOpenConnection: (Connection) -> Unit,
    onConnectAsGuest: (Connection) -> Unit,
    onObserveConnection: (Connection) -> Unit,
    onOpenInNewWindow: (Connection) -> Unit,
    onAddConnection: () -> Unit,
    onEditConnection: (Connection) -> Unit,
    onCloneConnection: (Connection) -> Unit,
    onOpenSettings: () -> Unit,
    onQuickEndpoint: (Connection) -> Unit,
    onQuickConnect: (host: String, port: Int, username: String?) -> Unit,
    onOpenNearby: (NearbyDevice) -> Unit,
    onConnectNearbyAsGuest: (NearbyServer) -> Unit,
) {
    ThemedSystemBarIcons()
    val previewState by previews.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(LibraryTab.Library) }
    var searchActive by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var selectedGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    var groupDialog by remember { mutableStateOf<GroupDialog?>(null) }
    var deleteGroup by remember { mutableStateOf<ConnectionGroup?>(null) }
    var deleteConnection by remember { mutableStateOf<Connection?>(null) }
    var deleteConnectionFailed by remember { mutableStateOf(false) }
    val requestDelete: (Connection) -> Unit = {
        deleteConnectionFailed = false
        deleteConnection = it
    }
    var view by rememberSaveable { mutableStateOf(LibraryView.Grid) }
    var viewMenuExpanded by remember { mutableStateOf(false) }
    var moreMenuExpanded by remember { mutableStateOf(false) }
    var quickConnectOpen by rememberSaveable { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    LaunchedEffect(searchActive) {
        if (searchActive) {
            focusRequester.requestFocus()
        }
    }

    LaunchedEffect(groups, selectedGroupId) {
        val selected = selectedGroupId
        if (selected != null && groups.none { it.id == selected }) {
            selectedGroupId = null
        }
    }

    val visible = remember(connections, query, sort, selectedGroupId) {
        val scoped = if (selectedGroupId == null) {
            connections
        } else {
            connections.filter { it.groupId == selectedGroupId }
        }
        val filtered = if (query.isBlank()) {
            scoped
        } else {
            scoped.filter { connection ->
                connection.name.contains(query, ignoreCase = true) ||
                    connection.address.contains(query, ignoreCase = true)
            }
        }
        filtered.sortedForLibrary(sort)
    }

    val mirroring = stringResource(R.string.library_nearby_screen_mirroring)
    val visibleNearby = nearby.filter { device ->
        device.name.contains(query, ignoreCase = true) ||
            device.subtitle(mirroring).contains(query, ignoreCase = true)
    }
    val showingSearch = searchActive
    Scaffold(
        topBar = {
            if (showingSearch) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                searchActive = false
                                query = ""
                                focusManager.clearFocus()
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.library_close_search),
                            )
                        }
                    },
                    title = {
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester),
                            decorationBox = { innerTextField ->
                                Box(Modifier.fillMaxWidth()) {
                                    if (query.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.library_search_placeholder),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    innerTextField()
                                }
                            },
                        )
                    },
                )
            } else {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(
                                when (tab) {
                                    LibraryTab.Nearby -> R.string.library_nearby_title
                                    LibraryTab.Library -> R.string.library_title
                                },
                            ),
                            fontWeight = FontWeight.SemiBold,
                        )
                    },
                    actions = {
                        IconButton(onClick = { searchActive = true }) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = stringResource(R.string.library_search),
                            )
                        }
                        IconButton(onClick = onAddConnection) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = stringResource(R.string.library_add_connection),
                            )
                        }
                        IconButton(onClick = { quickConnectOpen = true }) {
                            Icon(
                                imageVector = Icons.Outlined.Bolt,
                                contentDescription = stringResource(R.string.library_quick_connect),
                            )
                        }
                        if (tab == LibraryTab.Library) {
                            Box {
                                IconButton(onClick = { viewMenuExpanded = true }) {
                                    Icon(
                                        imageVector = when (view) {
                                            LibraryView.Grid -> Icons.Outlined.GridView
                                            LibraryView.List -> Icons.AutoMirrored.Outlined.ViewList
                                        },
                                        contentDescription = stringResource(R.string.library_view_options),
                                    )
                                }
                                ViewOptionsMenu(
                                    expanded = viewMenuExpanded,
                                    view = view,
                                    sort = sort,
                                    onDismiss = { viewMenuExpanded = false },
                                    onViewSelected = {
                                        view = it
                                        viewMenuExpanded = false
                                    },
                                    onSortSelected = {
                                        onSortChange(it)
                                        viewMenuExpanded = false
                                    },
                                )
                            }
                        }
                        Box {
                            IconButton(onClick = { moreMenuExpanded = true }) {
                                Icon(
                                    imageVector = Icons.Outlined.MoreVert,
                                    contentDescription = stringResource(R.string.library_more),
                                )
                            }
                            DropdownMenu(
                                expanded = moreMenuExpanded,
                                onDismissRequest = { moreMenuExpanded = false },
                            ) {
                                if (tab == LibraryTab.Nearby && iphone != null && discoverNearby) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.iphone_refresh)) },
                                        enabled = !iphone.discovery.busy,
                                        onClick = {
                                            moreMenuExpanded = false
                                            iphone.refresh()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.iphone_pair)) },
                                        enabled = !iphone.discovery.busy,
                                        onClick = {
                                            moreMenuExpanded = false
                                            iphone.pair()
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.library_settings)) },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Settings, contentDescription = null)
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        onOpenSettings()
                                    },
                                )
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == LibraryTab.Nearby,
                    onClick = {
                        tab = LibraryTab.Nearby
                        searchActive = false
                        query = ""
                        focusManager.clearFocus()
                    },
                    icon = {
                        if (!discoverNearby || nearby.isEmpty()) {
                            Icon(Icons.Outlined.Sensors, contentDescription = null)
                        } else {
                            BadgedBox(badge = { Badge { Text(nearby.size.toString()) } }) {
                                Icon(Icons.Outlined.Sensors, contentDescription = null)
                            }
                        }
                    },
                    label = { Text(stringResource(R.string.library_tab_nearby)) },
                )
                NavigationBarItem(
                    selected = tab == LibraryTab.Library,
                    onClick = {
                        if (tab != LibraryTab.Library) {
                            tab = LibraryTab.Library
                            searchActive = false
                            query = ""
                            focusManager.clearFocus()
                        }
                    },
                    icon = { Icon(Icons.Outlined.GridView, contentDescription = null) },
                    label = { Text(stringResource(R.string.library_tab_library)) },
                )
            }
        },
    ) { innerPadding ->
        if (tab == LibraryTab.Nearby) {
            NearbyContent(
                devices = visibleNearby,
                filtering = query.isNotBlank(),
                iphone = iphone,
                discoveryEnabled = discoverNearby,
                onOpen = onOpenNearby,
                onConnectAsGuest = onConnectNearbyAsGuest,
                onOpenSettings = onOpenSettings,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
        } else if (connections.isEmpty()) {
            EmptyLibrary(
                onAddConnection = onAddConnection,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                GroupChipsRow(
                    groups = groups,
                    selectedGroupId = selectedGroupId,
                    onSelect = { selectedGroupId = it },
                    onCreate = { groupDialog = GroupDialog.Create },
                    onRename = { groupDialog = GroupDialog.Rename(it) },
                    onDelete = { deleteGroup = it },
                    modifier = Modifier.padding(top = 8.dp),
                )
                Text(
                    text = pluralStringResource(R.plurals.library_count, visible.size, visible.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(
                        start = 16.dp,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = 4.dp,
                    ),
                )
                if (visible.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.library_no_results),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    val visibleIds = remember(visible) { visible.map { it.id } }
                    when (view) {
                        LibraryView.Grid -> LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = 4.dp),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                bottom = 24.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(visible, key = { _, it -> it.id }) { index, connection ->
                                val manual = sort == LibrarySortOrder.Manual
                                ConnectionCard(
                                    connection = connection,
                                    previews = previews,
                                    previewVersion = previewState.version(connection.id),
                                    onClick = { onOpenConnection(connection) },
                                    onObserve = { onObserveConnection(connection) },
                                    onConnectAsGuest = if (connection.protocol == ConnectionProtocol.Vnc && connection.platform == RemotePlatform.MacOS) {
                                        { onConnectAsGuest(connection) }
                                    } else null,
                                    onEdit = { onEditConnection(connection) },
                                    onClone = { onCloneConnection(connection) },
                                    onDelete = { requestDelete(connection) },
                                    onOpenInNewWindow = { onOpenInNewWindow(connection) },
                                    onMoveUp = if (manual && index > 0) {
                                        ({ onMoveConnection(connection.id, -1, visibleIds) })
                                    } else {
                                        null
                                    },
                                    onMoveDown = if (manual && index < visible.lastIndex) {
                                        ({ onMoveConnection(connection.id, 1, visibleIds) })
                                    } else {
                                        null
                                    },
                                )
                            }
                        }

                        LibraryView.List -> LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 4.dp,
                                bottom = 24.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            itemsIndexed(visible, key = { _, it -> it.id }) { index, connection ->
                                val manual = sort == LibrarySortOrder.Manual
                                ConnectionRow(
                                    connection = connection,
                                    onClick = { onOpenConnection(connection) },
                                    onObserve = { onObserveConnection(connection) },
                                    onConnectAsGuest = if (connection.protocol == ConnectionProtocol.Vnc && connection.platform == RemotePlatform.MacOS) {
                                        { onConnectAsGuest(connection) }
                                    } else null,
                                    onEdit = { onEditConnection(connection) },
                                    onClone = { onCloneConnection(connection) },
                                    onDelete = { requestDelete(connection) },
                                    onOpenInNewWindow = { onOpenInNewWindow(connection) },
                                    onMoveUp = if (manual && index > 0) {
                                        ({ onMoveConnection(connection.id, -1, visibleIds) })
                                    } else {
                                        null
                                    },
                                    onMoveDown = if (manual && index < visible.lastIndex) {
                                        ({ onMoveConnection(connection.id, 1, visibleIds) })
                                    } else {
                                        null
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (quickConnectOpen) {
        QuickConnectDialog(
            onEndpoint = { quickConnectOpen = false; onQuickEndpoint(it) },
            onDismiss = { quickConnectOpen = false },
            onConnect = { target ->
                quickConnectOpen = false
                onQuickConnect(target.host, target.port, target.username)
            },
        )
    }

    when (val dialog = groupDialog) {
        is GroupDialog.Create -> GroupNameDialog(
            title = stringResource(R.string.library_new_group),
            initialName = "",
            confirmLabel = stringResource(R.string.library_group_create),
            onDismiss = { groupDialog = null },
            onConfirm = { name ->
                groupDialog = null
                onAddGroup(name)
            },
        )

        is GroupDialog.Rename -> GroupNameDialog(
            title = stringResource(R.string.library_rename_group),
            initialName = dialog.group.name,
            confirmLabel = stringResource(R.string.library_group_rename),
            onDismiss = { groupDialog = null },
            onConfirm = { name ->
                groupDialog = null
                onRenameGroup(dialog.group.id, name)
            },
        )

        null -> Unit
    }

    deleteGroup?.let { group ->
        AlertDialog(
            onDismissRequest = { deleteGroup = null },
            title = { Text(stringResource(R.string.library_delete_group_title)) },
            text = { Text(stringResource(R.string.library_delete_group_body, group.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteGroup = null
                        onDeleteGroup(group.id)
                    },
                ) {
                    Text(
                        text = stringResource(R.string.library_delete_group_action),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteGroup = null }) {
                    Text(stringResource(R.string.library_cancel))
                }
            },
        )
    }

    deleteConnection?.let { connection ->
        AlertDialog(
            onDismissRequest = { deleteConnection = null },
            title = { Text(stringResource(R.string.library_delete_connection_title)) },
            text = {
                Text(
                    if (deleteConnectionFailed) {
                        stringResource(R.string.library_delete_connection_failed)
                    } else {
                        stringResource(R.string.library_delete_connection_body, connection.name)
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (onDeleteConnection(connection.id)) {
                        deleteConnection = null
                    } else {
                        deleteConnectionFailed = true
                    }
                }) {
                    Text(stringResource(R.string.library_delete_group_action), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConnection = null }) {
                    Text(stringResource(R.string.library_cancel))
                }
            },
        )
    }
}

@Composable
private fun GroupChipsRow(
    groups: List<ConnectionGroup>,
    selectedGroupId: String?,
    onSelect: (String?) -> Unit,
    onCreate: () -> Unit,
    onRename: (ConnectionGroup) -> Unit,
    onDelete: (ConnectionGroup) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LibraryChip(
            label = stringResource(R.string.library_group_all),
            selected = selectedGroupId == null,
            onClick = { onSelect(null) },
        )
        groups.forEach { group ->
            var menuExpanded by remember { mutableStateOf(false) }
            Box {
                LibraryChip(
                    label = group.name,
                    selected = selectedGroupId == group.id,
                    onClick = { onSelect(group.id) },
                    onLongClick = { menuExpanded = true },
                )
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.library_rename_group)) },
                        leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onRename(group)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.library_delete_group_title)) },
                        leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onDelete(group)
                        },
                    )
                }
            }
        }
        LibraryChip(
            label = stringResource(R.string.library_new_group),
            selected = false,
            icon = Icons.Outlined.Add,
            onClick = onCreate,
        )
    }
}

@Composable
private fun LibraryChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    icon: ImageVector? = null,
) {
    val container = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        Color.Transparent
    }
    val content = if (selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(container)
            .border(
                width = 1.dp,
                color = if (selected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant,
                shape = CircleShape,
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let {
            Icon(
                imageVector = it,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = content,
        )
    }
}

@Composable
private fun GroupNameDialog(
    title: String,
    initialName: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text(stringResource(R.string.library_group_name)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name) },
                enabled = name.isNotBlank(),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.library_cancel))
            }
        },
    )
}

@Composable
private fun ViewOptionsMenu(
    expanded: Boolean,
    view: LibraryView,
    sort: LibrarySortOrder,
    onDismiss: () -> Unit,
    onViewSelected: (LibraryView) -> Unit,
    onSortSelected: (LibrarySortOrder) -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        LibraryView.entries.forEach { option ->
            DropdownMenuItem(
                text = { Text(stringResource(option.labelRes)) },
                leadingIcon = {
                    MenuLead(
                        selected = option == view,
                        icon = when (option) {
                            LibraryView.Grid -> Icons.Outlined.GridView
                            LibraryView.List -> Icons.AutoMirrored.Outlined.ViewList
                        },
                    )
                },
                onClick = { onViewSelected(option) },
            )
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        LibrarySortOrder.entries.forEach { option ->
            DropdownMenuItem(
                text = { Text(stringResource(option.labelRes())) },
                leadingIcon = { MenuLead(selected = option == sort) },
                onClick = { onSortSelected(option) },
            )
        }
    }
}

@Composable
private fun MenuLead(selected: Boolean, icon: ImageVector? = null) {
    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
        when {
            selected -> Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            icon != null -> Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun QuickConnectDialog(
    onEndpoint: (Connection) -> Unit,
    onDismiss: () -> Unit,
    onConnect: (QuickConnectTarget) -> Unit,
) {
    val draftSaver = androidx.compose.runtime.saveable.listSaver<QuickDraft, String>(
        save = {
            val safe = it.resolved(false)
            val authority = safe.address.substringAfter("://").substringBefore('@')
            val sensitive = '@' in safe.address && ':' in authority
            listOf(if (sensitive) "" else safe.address, safe.user)
        },
        restore = { QuickDraft(it[0], it[1]) },
    )
    var vnc by rememberSaveable(stateSaver = draftSaver) { mutableStateOf(QuickDraft()) }
    var mac by rememberSaveable(stateSaver = draftSaver) { mutableStateOf(QuickDraft()) }
    var visitedMac by rememberSaveable { mutableStateOf(false) }
    var editedVnc by rememberSaveable { mutableStateOf(false) }
    var protocol by rememberSaveable { mutableStateOf(ConnectionProtocol.Vnc) }
    val hp = protocol == ConnectionProtocol.MacHighPerformance
    val sunshine = protocol == ConnectionProtocol.Sunshine
    var sunshineHost by remember { mutableStateOf("") }
    var hpBandwidth by rememberSaveable { mutableIntStateOf(0) }
    var hpSize by rememberSaveable { mutableStateOf("fit") }
    var tunnelId by rememberSaveable { mutableStateOf<String?>(null) }
    val tunnels by ConnectionStore.shared(LocalContext.current).tunnels.collectAsStateWithLifecycle()
    val tunnel = tunnels.singleOrNull { it.id == tunnelId && ConnectionProtocol.MacHighPerformance.accepts(it.kind) }
    val rawDraft = if (hp) mac else vnc
    val url = if (sunshine) sunshineHost else rawDraft.address
    val draft = remember(rawDraft, hp) { rawDraft.resolved(hp) }
    fun finishAddress() {
        if (sunshine) return
        if (hp) mac = mac.resolved(true) else vnc = vnc.resolved(false)
    }
    fun update(next: QuickDraft) {
        if (hp) mac = next else {
            editedVnc = true
            vnc = next
        }
    }
    val hpTarget = remember(mac, hp, tunnelId, tunnel, hpSize, hpBandwidth) {
        if (!hp || (tunnelId != null && tunnel == null)) null
        else draft.hp()?.copy(hpBandwidth = hpBandwidth, hpSize = hpSize, tunnelId = tunnelId, hpTunnelRevision = tunnel?.revision)
    }
    val target = remember(vnc, protocol) { if (hp || sunshine) null else vnc.vnc() }
    val sunshineTarget = remember(sunshineHost, protocol) {
        if (sunshine && protocol.engine?.available == true) parseQuickSunshine(sunshineHost) else null
    }
    val invalid = url.isNotBlank() && when {
        sunshine -> sunshineTarget == null
        hp -> !org.scrctl.android.gui.data.privateMacAddress(draft.address.trim())
        else -> target == null
    }
    val context = LocalContext.current
    val pickViewer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            onDismiss()
            context.startActivity(
                Intent(context, SpiceViewerActivity::class.java)
                    .setAction(Intent.ACTION_VIEW).setData(uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        }
    }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val userFocus = remember { FocusRequester() }
    fun connect() {
        if (sunshine) {
            if (tunnelId == null) sunshineTarget?.let(onEndpoint)
            return
        }
        val store = ConnectionStore.shared(context)
        if (hp) hpTarget?.let {
            store.rememberUsername(it.protocol, it.username)
            onEndpoint(it)
        } else target?.let {
            store.rememberUsername(ConnectionProtocol.Vnc, it.username.orEmpty())
            onConnect(it)
        }
    }

    AlertDialog(
        modifier = Modifier.imePadding(),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.library_quick_connect)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ProtocolPicker(protocol, quick = true) {
                    val next = it == ConnectionProtocol.MacHighPerformance
                    if (it != protocol) {
                        finishAddress()
                        if (next && !visitedMac) {
                            mac = vnc.toHp()
                            visitedMac = true
                        } else if (it == ConnectionProtocol.Vnc && hp && !editedVnc) {
                            vnc = mac
                            editedVnc = true
                        }
                        keyboard?.hide()
                        protocol = it
                    }
                }
                if (hp) Text(
                    text = stringResource(R.string.hp_trust),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = { if (sunshine) sunshineHost = it else update(rawDraft.copy(address = it)) },
                    singleLine = true,
                    label = { Text(stringResource(if (hp || sunshine) R.string.editor_host else R.string.library_quick_connect_url)) },
                    placeholder = { Text(when {
                        sunshine -> "192.168.1.10:47989"
                        hp -> "192.168.1.10"
                        else -> "vnc://user@host:5900"
                    }) },
                    isError = invalid,
                    supportingText = {
                        Text(
                            stringResource(
                                if (sunshine) {
                                    if (invalid) R.string.sunshine_bad_address else R.string.sunshine_quick
                                } else if (hp) R.string.hp_quick else if (invalid) {
                                    R.string.library_quick_connect_invalid
                                } else {
                                    R.string.library_quick_connect_hint
                                },
                            ),
                        )
                    },
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Uri,
                        imeAction = if (sunshine) ImeAction.Go else ImeAction.Next,
                    ),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                        onNext = { if (!sunshine) userFocus.requestFocus() },
                        onGo = { connect() },
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onFocusChanged { if (!it.isFocused) finishAddress() },
                )
                fun setAccount(value: String) = update(draft.copy(user = value))
                if (!sunshine) OutlinedTextField(
                    value = draft.user, onValueChange = ::setAccount, singleLine = true,
                    label = { Text(stringResource(R.string.editor_username)) },
                    trailingIcon = {
                        org.scrctl.android.gui.ui.editor.UsernameMenu(
                            if (hp) ConnectionProtocol.MacHighPerformance else ConnectionProtocol.Vnc,
                            draft.user, target?.host ?: draft.address.trim(), ::setAccount,
                        )
                    },
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Go),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { connect() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(userFocus),
                )
                if (hp || sunshine) TunnelPicker(protocol, tunnels, tunnelId, false, null, emptyList()) {
                    id, _ -> tunnelId = id
                }
                if (sunshine) Text(
                    stringResource(R.string.sunshine_direct_only),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (tunnelId != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (hp) {
                    ResolutionPicker(hpSize) { hpSize = it }
                    HpBandwidthPicker(hpBandwidth) { hpBandwidth = it }
                }
                if (!hp && !sunshine) TextButton(onClick = { pickViewer.launch(arrayOf("*/*")) }) {
                    Text(stringResource(R.string.spice_file_open))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = ::connect,
                enabled = target != null || hpTarget != null || (sunshineTarget != null && tunnelId == null),
            ) {
                Text(stringResource(R.string.library_quick_connect_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.library_cancel))
            }
        },
    )
}

@Composable
private fun ConnectionCard(
    connection: Connection,
    previews: ConnectionPreviewStore,
    previewVersion: ConnectionPreviewStore.Version?,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onClone: () -> Unit,
    onDelete: () -> Unit,
    onObserve: () -> Unit,
    onConnectAsGuest: (() -> Unit)?,
    onOpenInNewWindow: () -> Unit,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
) {
    val preview = if (previewVersion != null) {
        val loaded by produceState<ImageBitmap?>(null, connection.id, previewVersion) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    previews.read(connection.id, previewVersion)?.let { bytes ->
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                    }
                }.getOrNull()
            }
        }
        loaded
    } else {
        null
    }
    val gradient = (connection.accent ?: autoAccent(connection.name)).gradient
    val editDescription = stringResource(R.string.library_edit_connection)
    var menuExpanded by remember { mutableStateOf(false) }

    Box {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = { menuExpanded = true },
            ),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Brush.linearGradient(listOf(gradient.start, gradient.end))),
            ) {
                if (preview != null) {
                    Image(
                        bitmap = preview,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(10.dp)
                            .size(30.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color.Black.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Monitor,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
                FilledTonalIconButton(
                    onClick = onEdit,
                    modifier = Modifier.align(Alignment.TopEnd),
                ) {
                    Icon(imageVector = Icons.Outlined.Edit, contentDescription = editDescription)
                }
            }
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = connection.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = connection.address,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
        if (onConnectAsGuest != null) {
            GuestMenuItem {
                menuExpanded = false
                onConnectAsGuest()
            }
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.library_connect_in_observe_mode)) },
            leadingIcon = { Icon(Icons.Outlined.Visibility, contentDescription = null) },
            onClick = {
                menuExpanded = false
                onObserve()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.session_open_in_new_window)) },
            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null) },
            onClick = {
                menuExpanded = false
                onOpenInNewWindow()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.library_edit_connection)) },
            leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
            onClick = {
                menuExpanded = false
                onEdit()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.library_clone_connection)) },
            leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
            onClick = {
                menuExpanded = false
                onClone()
            },
        )
        MoveMenuItems(
            onMoveUp = onMoveUp,
            onMoveDown = onMoveDown,
            onDismiss = { menuExpanded = false },
        )
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        DropdownMenuItem(
            text = { Text(stringResource(R.string.library_delete_connection_title)) },
            leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
            onClick = {
                menuExpanded = false
                onDelete()
            },
        )
    }
    }
}

@Composable
private fun ConnectionRow(
    connection: Connection,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onClone: () -> Unit,
    onDelete: () -> Unit,
    onObserve: () -> Unit,
    onConnectAsGuest: (() -> Unit)?,
    onOpenInNewWindow: () -> Unit,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
) {
    val gradient = (connection.accent ?: autoAccent(connection.name)).gradient
    val editDescription = stringResource(R.string.library_edit_connection)
    var menuExpanded by remember { mutableStateOf(false) }

    Box {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = { menuExpanded = true },
            ),
        shape = RoundedCornerShape(18.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Brush.linearGradient(listOf(gradient.start, gradient.end))),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                        .size(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color.Black.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Monitor,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = connection.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = connection.address,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onEdit) {
                Icon(
                    imageVector = Icons.Outlined.Edit,
                    contentDescription = editDescription,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
        if (onConnectAsGuest != null) {
            GuestMenuItem {
                menuExpanded = false
                onConnectAsGuest()
            }
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.library_connect_in_observe_mode)) },
            leadingIcon = { Icon(Icons.Outlined.Visibility, contentDescription = null) },
            onClick = {
                menuExpanded = false
                onObserve()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.session_open_in_new_window)) },
            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null) },
            onClick = {
                menuExpanded = false
                onOpenInNewWindow()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.library_edit_connection)) },
            leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
            onClick = {
                menuExpanded = false
                onEdit()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.library_clone_connection)) },
            leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
            onClick = {
                menuExpanded = false
                onClone()
            },
        )
        MoveMenuItems(
            onMoveUp = onMoveUp,
            onMoveDown = onMoveDown,
            onDismiss = { menuExpanded = false },
        )
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        DropdownMenuItem(
            text = { Text(stringResource(R.string.library_delete_connection_title)) },
            leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
            onClick = {
                menuExpanded = false
                onDelete()
            },
        )
    }
    }
}

@Composable
private fun MoveMenuItems(
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    if (onMoveUp == null && onMoveDown == null) return
    HorizontalDivider(Modifier.padding(vertical = 4.dp))
    onMoveUp?.let { move ->
        DropdownMenuItem(
            text = { Text(stringResource(R.string.library_move_up)) },
            leadingIcon = { Icon(Icons.Outlined.ArrowUpward, contentDescription = null) },
            onClick = {
                onDismiss()
                move()
            },
        )
    }
    onMoveDown?.let { move ->
        DropdownMenuItem(
            text = { Text(stringResource(R.string.library_move_down)) },
            leadingIcon = { Icon(Icons.Outlined.ArrowDownward, contentDescription = null) },
            onClick = {
                onDismiss()
                move()
            },
        )
    }
}

@Composable
private fun NearbyContent(
    devices: List<NearbyDevice>,
    filtering: Boolean,
    iphone: IphoneIntegration?,
    discoveryEnabled: Boolean,
    onOpen: (NearbyDevice) -> Unit,
    onConnectAsGuest: (NearbyServer) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!discoveryEnabled) {
        NearbyEmpty(
            title = stringResource(R.string.library_nearby_off_title),
            body = stringResource(R.string.library_nearby_off_body),
            modifier = modifier,
        ) {
            TextButton(onClick = onOpenSettings) {
                Text(stringResource(R.string.library_nearby_off_action))
            }
        }
        return
    }

    val status = iphone?.discovery
    if (devices.isEmpty() && !filtering && status?.message == null &&
        status?.canCancel != true && status?.pin == null
    ) {
        NearbyEmpty(
            title = stringResource(R.string.library_nearby_empty_title),
            body = stringResource(R.string.library_nearby_empty_body),
            modifier = modifier,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
        }
        return
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(
                text = pluralStringResource(R.plurals.library_nearby_count, devices.size, devices.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 2.dp),
            )
        }
        if (status?.pin != null) {
            item { Text(stringResource(R.string.iphone_pin, status.pin)) }
        }
        if (status?.message != null) {
            item { Text(status.message) }
        }
        if (status?.canCancel == true) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    TextButton(onClick = iphone.cancel) { Text(stringResource(R.string.iphone_cancel)) }
                }
            }
        }
        items(devices, key = NearbyDevice::id) { device ->
            NearbyRow(
                device = device,
                onClick = { onOpen(device) },
                onConnectAsGuest = if (device is NearbyDevice.Vnc) {
                    { onConnectAsGuest(device.server) }
                } else null,
                enabled = device !is NearbyDevice.Iphone || status?.busy != true,
                onPrepare = if (device is NearbyDevice.Iphone && iphone != null && !iphone.discovery.busy) {
                    { iphone.prepare(device) }
                } else null,
            )
        }
    }
}

@Composable
private fun NearbyEmpty(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: @Composable () -> Unit,
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(76.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Sensors,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(34.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        action()
    }
}

private fun NearbyDevice.subtitle(mirroring: String): String = when (this) {
    is NearbyDevice.Vnc -> server.address
    is NearbyDevice.Iphone -> mirroring
}

@Composable
private fun NearbyRow(
    device: NearbyDevice,
    onClick: () -> Unit,
    enabled: Boolean,
    onPrepare: (() -> Unit)?,
    onConnectAsGuest: (() -> Unit)?,
) {
    val gradient = autoAccent(device.name).gradient
    val subtitle = device.subtitle(stringResource(R.string.library_nearby_screen_mirroring))

    var menuExpanded by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)
    Box {
        ElevatedCard(
            modifier = Modifier.fillMaxWidth().clip(shape).combinedClickable(
                enabled = enabled,
                onClick = onClick,
                onLongClick = onConnectAsGuest?.let { { menuExpanded = true } },
            ),
            shape = shape,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Brush.linearGradient(listOf(gradient.start, gradient.end))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (device is NearbyDevice.Iphone) Icons.Outlined.PhoneIphone
                            else Icons.Outlined.Monitor,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = device.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = if (device is NearbyDevice.Vnc) FontFamily.Monospace else null,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (onPrepare != null) {
                    var actionsOpen by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { actionsOpen = true }) {
                            Icon(Icons.Outlined.MoreVert, stringResource(R.string.library_more))
                        }
                        DropdownMenu(expanded = actionsOpen, onDismissRequest = { actionsOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.iphone_prepare)) },
                                onClick = {
                                    actionsOpen = false
                                    onPrepare()
                                },
                            )
                        }
                    }
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        if (onConnectAsGuest != null) {
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                GuestMenuItem {
                    menuExpanded = false
                    onConnectAsGuest()
                }
            }
        }
    }
}

@Composable
private fun EmptyLibrary(onAddConnection: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(88.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Monitor,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(40.dp),
            )
        }
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.library_empty_title),
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.library_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onAddConnection) {
            Icon(Icons.Outlined.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.library_empty_action))
        }
    }
}

@Composable
private fun GuestMenuItem(onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.library_mac_connect_as_guest)) },
        leadingIcon = { Icon(Icons.Outlined.PersonAdd, contentDescription = null) },
        onClick = onClick,
    )
}
