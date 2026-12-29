package org.scrctl.android.gui.ui.session

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import org.scrctl.android.gui.data.ToolbarDock
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.automirrored.outlined.KeyboardReturn
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.KeyboardHide
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.SettingsStore
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.DisconnectAction
import org.scrctl.android.gui.data.FrameUpdateMode
import org.scrctl.android.gui.data.FrameRenderer
import org.scrctl.android.gui.data.FrameUpdatePolicy
import org.scrctl.android.gui.data.QualityPreset
import org.scrctl.android.gui.data.RemotePlatform
import org.scrctl.android.gui.data.SessionPointerMode
import org.scrctl.android.gui.data.SshKey
import org.scrctl.android.gui.session.ClipboardEncodingException
import org.scrctl.android.gui.session.CredentialChallenge
import org.scrctl.android.gui.session.proxmoxAccount
import org.scrctl.android.gui.ui.common.ProxmoxLoginDialog
import org.scrctl.android.gui.session.SessionClipboard
import org.scrctl.android.gui.session.MacSessionChoice
import org.scrctl.android.gui.session.HpRemoteSession
import org.scrctl.android.gui.session.SunshineRemoteSession
import org.scrctl.android.gui.data.sunshineEndpoint
import org.scrctl.android.gui.data.sameEndpoint
import org.scrctl.android.gui.session.RemoteSession
import org.scrctl.android.gui.session.sendChord
import org.scrctl.android.gui.session.DisplayScreen
import org.scrctl.android.gui.session.SessionEvent
import org.scrctl.android.gui.session.SpiceUploadTarget
import org.scrctl.android.gui.session.uploadPickedFiles
import org.scrctl.android.gui.session.uploadSpiceDocument
import org.scrctl.android.gui.session.SessionProvider
import org.scrctl.android.gui.session.UniFfiRemoteSession
import org.scrctl.android.gui.ui.theme.SystemBarIconAppearance
import org.scrctl.android.gui.ui.theme.findActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val SessionBackdrop = Color(0xFF060808)


private enum class SessionStatus { Connecting, Connected, Disconnected, Failed }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SessionScreen(
    connection: Connection,
    sshKey: SshKey?,
    quality: QualityPreset,
    frameRenderer: FrameRenderer,
    onQualityChange: (QualityPreset) -> Unit,
    onFrameUpdatePolicyChange: (FrameUpdatePolicy) -> Unit,
    onRemember: (Connection) -> Boolean,
    onPreferredDisplayChange: (Int?) -> Unit,
    onConnected: () -> Unit,
    onExit: () -> Unit,
    observeOnly: Boolean = false,
    asGuest: Boolean = false,
    initialPointerMode: SessionPointerMode,
    onObserveModeSelected: (Boolean) -> Unit,
    onPointerModeChanged: (SessionPointerMode) -> Unit,
    viewer: uniffi.rfb_ffi.SpiceViewerFile? = null,
) {
    val hp = connection.isHp
    val sunshine = remember(connection.id) { connection.isSunshine }
    val video = hp || sunshine
    var pinchStartedAtFit by remember(connection.id) { mutableStateOf<Boolean?>(null) }
    val context = LocalContext.current
    var gestureSettings by rememberGestureSettings()
    val settings = remember(context.applicationContext) { SettingsStore(context.applicationContext) }
    val dock by remember(settings) { settings.observeToolbarDock() }.collectAsStateWithLifecycle(settings.toolbarDock())
    var restore by remember(settings) { mutableStateOf(settings.restorePosition().let { Offset(it.first, it.second) }) }
    val toolbarUpdates = remember(settings) { settings.observeToolbarItems() }
    val toolbarItems by toolbarUpdates.collectAsStateWithLifecycle(initialValue = settings.load().toolbarItems)
    val cursorUpdates = remember(settings) { settings.observeShowRemoteCursor() }
    val showRemoteCursor by cursorUpdates.collectAsStateWithLifecycle(initialValue = settings.showRemoteCursor())
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val snackbarHostState = remember { SnackbarHostState() }

    val spice = remember(connection.id) { connection.isSpice }
    var clipboardSharing by rememberSaveable(connection.id) {
        mutableStateOf(!video && viewer == null && connection.sharedClipboard)
    }
    var observing by rememberSaveable(connection.id, observeOnly) {
        mutableStateOf(observeOnly || connection.startInObserveMode)
    }
    var frameUpdatePolicy by rememberSaveable(connection.id) { mutableStateOf(connection.frameUpdatePolicy) }
    val login = remember(connection.id) { SessionLogin(connection, !video && !spice && asGuest) }
    val session: RemoteSession = remember(connection.id, observeOnly, login.generation, frameRenderer) {
        val attempt = login.attempt.copy(sharedClipboard = clipboardSharing, frameUpdatePolicy = frameUpdatePolicy)
        SessionProvider.create(
            context, attempt, quality, sshKey, startInObserveMode = observing,
            enableVulkan = frameRenderer == FrameRenderer.Hardware,
            viewer = viewer,
        )
    }

    val spiceReadOnly = remember(session) { (spice && observing) || (video && observeOnly) }
    val sunshinePrompt = (session as? SunshineRemoteSession)?.setup?.prompt?.collectAsStateWithLifecycle()?.value
    var hpFallback by remember(session) { mutableStateOf(false) }
    var hpReenter by remember(session) { mutableStateOf(false) }
    val recovery = remember(session) { SessionRecovery(singleUseViewer = viewer != null) }
    val connectionProgress = remember(session) {
        SessionConnectionProgress(login.usingGuestAccess, SystemClock.elapsedRealtime())
    }
    val frameRecovery = remember(session) { SessionFrameRecovery() }
    var networkPath by remember(context) { mutableStateOf<SessionNetworkPath?>(null) }
    var lastRemoteSequence by remember(session) { mutableLongStateOf(0L) }
    var probeRequested by remember(session) { mutableStateOf(false) }
    var lastDownloadProgressAt by remember(session) { mutableStateOf<Long?>(null) }
    var downloadBytes by remember(session) { mutableLongStateOf(0L) }
    var downloadProgressHandle by remember(session) { mutableStateOf<Int?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = LocalActivity.current
    var backgroundPaused by remember(session) { mutableStateOf(false) }
    var foreground by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    var agent by remember(session) { mutableStateOf(SessionEvent.SpiceAgent()) }
    fun clipboardAvailable() = !sunshine && (if (hp) !observing else !spice || (agent.clipboard && !observing))
    val manager = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    val clipboard = remember(session) {
        SessionClipboard(
            shared = clipboardSharing,
            manualOnly = viewer != null,
            pushOnlyFallback = !spice,
            read = {
                // Only read inline text. Coercing a URI could open a content provider.
                manager?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
            },
            write = { manager?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.app_name), it)) },
        )
    }
    var clipboardFetch by remember(session) { mutableStateOf<Job?>(null) }
    var clipboardFetchRequested by remember(session) { mutableStateOf(false) }
    var clipboardSendRequested by remember(session) { mutableStateOf(false) }
    var typingRequested by remember(session) { mutableStateOf(false) }
    var keyboardPreview by remember(session) { mutableStateOf<KeyboardPreview?>(null) }

    fun dismissTyping() {
        typingRequested = false
        keyboardPreview?.sending?.cancel()
        keyboardPreview = null
    }

    var status by remember { mutableStateOf(SessionStatus.Connecting) }
    var desktopWidth by remember { mutableIntStateOf(0) }
    var desktopHeight by remember { mutableIntStateOf(0) }
    var frame by remember { mutableStateOf<SessionEvent.Frame?>(null) }
    val viewport = remember(scope) { SessionViewport(scope) }
    var zoom by viewport::zoom
    var pan by viewport::pan
    var trackpadPosition by viewport::trackpadPosition
    var pressIndicator by remember { mutableStateOf<PressIndicator?>(null) }
    var clipboardDraft by remember(session) { mutableStateOf<String?>(null) }
    val showClipboardDialog = clipboardDraft != null
    var showTraffic by remember(session) { mutableStateOf(false) }
    var showDiagnostics by remember(session) { mutableStateOf(false) }
    val presentationMeter = if (showDiagnostics && status == SessionStatus.Connected) {
        rememberFrameSubmissionMeter(view, session)
    } else {
        null
    }
    var isExiting by remember { mutableStateOf(false) }
    var chromeVisible by rememberSaveable { mutableStateOf(true) }
    var keyboardBarHeight by remember { mutableIntStateOf(0) }
    var previewDock by remember { mutableStateOf<ToolbarDock?>(null) }
    var hpLocalIME by remember(session) { mutableStateOf(false) }
    var keyboardActive by remember { mutableStateOf(false) }
    var inputState by remember(session) { mutableStateOf(SessionInputState()) }
    val held = remember(session) { HeldModifiers(session::sendKey) }
    LaunchedEffect(keyboardActive, session) { if (!keyboardActive) held.clear() }
    var cursorShape by remember(session) { mutableStateOf<SessionEvent.Cursor?>(null) }
    var cursorPosition by remember { mutableStateOf<IntOffset?>(null) }
    var pointerMode by rememberSaveable(connection.id) { mutableStateOf(initialPointerMode) }
    val trackpadMode = pointerMode == SessionPointerMode.Trackpad
    var desktopScreens by remember { mutableStateOf<List<DisplayScreen>>(emptyList()) }
    var needsMacSessionChoice by remember(session) { mutableStateOf(false) }
    var supportsCurtainMode by remember(session) { mutableStateOf(false) }
    var isAppleRemote by remember(session) { mutableStateOf(false) }
    var supportsFileUpload by remember(session) { mutableStateOf(false) }
    var audioSupported by remember(session) { mutableStateOf(false) }
    var playAudio by remember(session) { mutableStateOf(false) }
    LaunchedEffect(session, playAudio, foreground, isExiting, audioSupported, status, backgroundPaused) {
        if (session is SunshineRemoteSession) {
            if (status == SessionStatus.Connected) {
                session.setAudioEnabled(playAudio && audioSupported && foreground && !isExiting)
            }
            return@LaunchedEffect
        }
        if (!playAudio || !foreground || backgroundPaused) return@LaunchedEffect
        if (!audioSupported || isExiting || status != SessionStatus.Connected) {
            playAudio = false
            return@LaunchedEffect
        }
        try {
            session.playSpiceAudio()
            playAudio = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            if (playAudio && !isExiting && status == SessionStatus.Connected) {
                playAudio = false
                scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.spice_playback_failed)) }
            }
        }
    }
    var supportsFileDownload by remember(session) { mutableStateOf(false) }
    var changingQuality by remember(session) { mutableStateOf(false) }
    var changingFrameMode by remember(session) { mutableStateOf(false) }
    var canResizeDesktop by remember(session) { mutableStateOf(false) }
    val resolution = remember(session) { RemoteResolutionState(spice) }
    var frameUpdateMode by remember(session) { mutableStateOf<FrameUpdateMode?>(null) }
    var liveUpdatesAvailable by remember(session) { mutableStateOf(false) }
    var selectedDisplayId by remember(session) { mutableStateOf<Int?>(null) }
    var pendingDisplayRestore by remember(session) {
        mutableStateOf(connection.preferredDisplayId.takeIf { connection.rememberSelectedDisplay })
    }
    val currentConnection by rememberUpdatedState(connection)
    val displaySwitch = remember(session) { Mutex() }
    var showDownloadDialog by remember { mutableStateOf(false) }
    var pendingDownload by remember { mutableStateOf<PendingDownload?>(null) }
    var downloadLabel by remember { mutableStateOf<String?>(null) }
    var showFileTransfers by remember { mutableStateOf(false) }
    var disconnectRequest by remember(session) { mutableStateOf<DisconnectRequest?>(null) }
    var sentFiles by remember { mutableStateOf<List<SessionTransferItem>>(emptyList()) }
    var receivedFiles by remember { mutableStateOf<List<SessionTransferItem>>(emptyList()) }
    var pendingUpload by remember { mutableStateOf<PendingUpload?>(null) }
    var uploadJob by remember { mutableStateOf<Job?>(null) }
    var uploadLabel by remember { mutableStateOf<String?>(null) }

    var spicePickerTarget by remember(session) { mutableStateOf<SpiceUploadTarget?>(null) }

    fun cancelSpiceUpload() {
        spicePickerTarget = null
        uploadJob?.cancel()
        uploadJob = null
        pendingUpload = null
        uploadLabel = null
    }

    fun resetTransferProgress(): PendingDownload? {
        spicePickerTarget = null
        val unfinished = pendingDownload
        uploadJob?.cancel()
        uploadJob = null
        pendingUpload = null
        pendingDownload = null
        uploadLabel = null
        downloadLabel = null
        return unfinished
    }

    val spiceFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = spicePickerTarget
        spicePickerTarget = null
        if (target == null || uri == null || !spice || !agent.upload || observing || spiceReadOnly ||
            pendingUpload != null || status != SessionStatus.Connected || isExiting
        ) return@rememberLauncherForActivityResult
        val pending = PendingUpload(target.id.toInt(), listOf(uri))
        pendingUpload = pending
        uploadLabel = context.getString(R.string.spice_upload_pending)
        uploadJob = scope.launch {
            val message = try {
                val name = uploadSpiceDocument(target, uri, context.contentResolver, context.cacheDir)
                if (pendingUpload !== pending || observing || isExiting) return@launch
                sentFiles = listOf(SessionTransferItem(name, context.getString(R.string.spice_guest))) + sentFiles
                context.resources.getQuantityString(R.plurals.session_upload_done, 1, 1)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (pendingUpload !== pending || isExiting) return@launch
                context.getString(R.string.spice_upload_failed)
            } finally {
                if (pendingUpload === pending) {
                    pendingUpload = null
                    uploadLabel = null
                    uploadJob = null
                }
            }
            snackbarHostState.showSnackbar(message)
        }
    }

    var hpPicker by remember(session) { mutableStateOf<Job?>(null) }
    val sendFilePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (session is HpRemoteSession) {
            val valid = session.finishUploadPicker(hpPicker)
            hpPicker = null
            if (!valid) return@rememberLauncherForActivityResult
        }
        if (spice || observing || !supportsFileUpload || uris.isEmpty() || pendingUpload != null || status != SessionStatus.Connected) {
            return@rememberLauncherForActivityResult
        }
        val handle = session.nextTransferHandle()
        pendingUpload = PendingUpload(handle, uris)
        uploadLabel = context.getString(R.string.session_upload_preparing)
        scope.launch {
            try {
                session.announceUpload(
                    handle,
                    uris.indices.map { index -> "file:///android/$index" },
                )
                if (session is HpRemoteSession) {
                    delay(15_000)
                    // The Mac requests the data only if its drop target accepts the drag.
                    if (pendingUpload?.handle == handle && uploadJob == null) {
                        pendingUpload = null
                        uploadLabel = null
                        runCatching { session.cancelTransfer(handle) }
                        snackbarHostState.showSnackbar(context.getString(R.string.hp_drop_timeout))
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (pendingUpload?.handle == handle) {
                    pendingUpload = null
                    uploadLabel = null
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.session_upload_failed, error.message ?: ""),
                    )
                }
            }
        }
    }

    val focusRequester = remember { FocusRequester() }
    val pointerMemory = remember(session) { PointerMemory() }
    val taps = remember(session) { DeferredTapController() }
    val twoFingerTaps = remember(session) { DeferredTapController() }
    val trackPointer: (Int, Int) -> Unit = { x, y ->
        cursorPosition = IntOffset(x, y)
        pointerMemory.remember(x, y)
    }

    val toggleObserveMode: (Boolean) -> Unit = { enabled ->
        disconnectRequest = null
        if (enabled) held.clear()
        session.setObserveMode(enabled)
        observing = enabled
        onObserveModeSelected(enabled)
        if (enabled) {
            if (spice) resolution.choose()
            dismissTyping()
            keyboardActive = false
            held.clear()
            clipboardDraft = null
            clipboardSendRequested = false
            clipboardFetchRequested = false
            clipboardFetch?.cancel()
            pressIndicator = null
            taps.cancel()
            if (spice) cancelSpiceUpload()
            val pending = pendingUpload
            pendingUpload = null
            if (pending != null) {
                scope.launch { runCatching { session.cancelTransfer(pending.handle) } }
            }
        }
    }


    val imeVisible = WindowInsets.isImeVisible
    // Focus may survive the IME being dismissed with Back. Drop the accessory row shortly
    // after the IME really goes away, but leave enough time for it to open on slow devices.
    LaunchedEffect(keyboardActive, imeVisible) {
        if (keyboardActive && !imeVisible) {
            delay(IME_OPEN_GRACE_MS)
            keyboardActive = false
        }
    }

    LaunchedEffect(keyboardActive) {
        if (keyboardActive) {
            focusRequester.requestFocus()
        } else {
            focusManager.clearFocus()
        }
    }

    val exitSession: () -> Unit = {
        if (!isExiting) {
            isExiting = true
            val unfinished = resetTransferProgress()
            if (status == SessionStatus.Connecting && unfinished == null) {
                session.close()
                onExit()
            } else {
                scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    try {
                        session.disconnect()
                    } finally {
                        discardDownload(unfinished)
                        onExit()
                    }
                }
            }
        }
    }

    val requestExit: () -> Unit = {
        disconnectRequest = DisconnectRequest.create(
            currentConnection, status == SessionStatus.Connected && !observing,
            interruptsTransfers = pendingUpload != null || pendingDownload != null,
        )
        if (disconnectRequest == null) exitSession()
    }
    BackHandler { requestExit() }
    // When the soft keyboard is up, Back should close it before it disconnects.
    BackHandler(enabled = keyboardActive) { keyboardActive = false }

    if (connection.keepScreenAwake && status == SessionStatus.Connected && foreground && !isExiting) {
        DisposableEffect(view) {
            val wasKeepingScreenOn = view.keepScreenOn
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = wasKeepingScreenOn }
        }
    }

    val atFit = pinchStartedAtFit ?: (zoom <= ZOOM_ACTIVE_EPSILON)
    SessionSystemBars(!atFit)
    // Extend under the gesture handle, but never behind navigation buttons.
    val fittedInsets = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
        .union(WindowInsets.displayCutout)
        .union(WindowInsets.tappableElement)
    if (session is HpRemoteSession && connection.hpSize.startsWith("fit")) {
        // Measure outside the canvas. Neither Scrctl chrome nor the IME changes the desktop.
        val window = LocalWindowInfo.current.containerSize
        val system = fittedInsets.union(WindowInsets.statusBarsIgnoringVisibility)
        val density = LocalDensity.current
        val direction = LocalLayoutDirection.current
        val w = window.width - system.getLeft(density, direction) - system.getRight(density, direction)
        val h = window.height - system.getTop(density) - system.getBottom(density)
        LaunchedEffect(session, w, h, imeVisible) {
            if (!imeVisible) session.screen(w, h)
        }
    }

    fun resetDisplayPointer() {
        viewport.stopRecentering()
        taps.cancel()
        twoFingerTaps.cancel()
        pointerMemory.reset()
        cursorPosition = null
        trackpadPosition = Offset(0.5f, 0.5f)
    }

    suspend fun selectDisplay(id: Int?, userInitiated: Boolean) {
        try {
            if (!userInitiated || id != selectedDisplayId) {
                held.clear()
                if (spice) session.releaseHeldInput() else session.selectDisplay(id)
                resetDisplayPointer()
            }
            selectedDisplayId = id
            pendingDisplayRestore = null
            if (userInitiated) {
                onPreferredDisplayChange(id)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (userInitiated) {
                scope.launch {
                    snackbarHostState.showSnackbar(
                        error.message ?: context.getString(R.string.session_displays),
                    )
                }
            }
        }
    }

    fun shareLocalText() {
        if (viewer != null || !clipboardAvailable() || observing || !foreground ||
            status != SessionStatus.Connected || !clipboardSharing || isExiting
        ) return
        val text = clipboard.reply(view.hasWindowFocus(), suppressEcho = spice) ?: return
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                if (clipboardAvailable() && clipboardSharing && !observing && view.hasWindowFocus()) {
                    session.sendClipboard(text, automatic = true)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                Log.d("SessionScreen", "Automatic clipboard send failed (${error.javaClass.simpleName})")
            }
        }
    }

    fun resetClipboard() {
        clipboard.reset()
        clipboardFetchRequested = false
        clipboardSendRequested = false
        clipboardFetch?.cancel()
        clipboardDraft = null
    }

    LaunchedEffect(session) {
        session.events.collect { event ->
            if (isExiting) return@collect
            if (spice && !(backgroundPaused && event == SessionEvent.Connecting)) resolution.spiceEvent(event)
            when (event) {
                SessionEvent.BackgroundPaused -> {
                    backgroundPaused = true
                    inputState = inputState.suspendInput(true)
                    status = SessionStatus.Connecting
                    frame = null
                    agent = SessionEvent.SpiceAgent()
                    resetClipboard()
                    frameRecovery.reset()
                    lastRemoteSequence = 0L
                    probeRequested = false
                }
                SessionEvent.RefreshOnResume -> {
                    if (foreground && !login.usingGuestAccess) {
                        probeRequested = false
                        frameRecovery.refreshStarted(SystemClock.elapsedRealtime())
                    }
                }
                SessionEvent.MacSessionChoiceRequired -> {
                    disconnectRequest = null
                    needsMacSessionChoice = true
                    status = SessionStatus.Failed
                }
                is SessionEvent.InputSuspended -> {
                    inputState = inputState.suspendInput(event.suspended)
                    if (event.suspended) {
                        held.clear()
                        taps.cancel()
                        twoFingerTaps.cancel()
                        pressIndicator = null
                        dismissTyping()
                        session.releaseHeldInput()
                    }
                }
                SessionEvent.Connecting -> {
                    inputState = inputState.suspendInput(true)
                    held.clear()
                    taps.cancel()
                    twoFingerTaps.cancel()
                    pressIndicator = null
                    dismissTyping()
                    connectionProgress.start(login.usingGuestAccess, SystemClock.elapsedRealtime())
                    // No picker or transfer is interrupted by a planned suspension. Retain the
                    // viewport, audio preference and display selection on this same session.
                    if (backgroundPaused && (spice || video)) return@collect
                    disconnectRequest = null
                    needsMacSessionChoice = false
                    supportsCurtainMode = false
                    isAppleRemote = false
                    canResizeDesktop = false
                    frameUpdateMode = null
                    liveUpdatesAvailable = false
                    audioSupported = false
                    playAudio = false
                    supportsFileUpload = false
                    supportsFileDownload = false
                    agent = SessionEvent.SpiceAgent()
                    resetClipboard()
                    if (spice || sunshine) {
                        keyboardActive = false
                        resetDisplayPointer()
                    }
                    status = SessionStatus.Connecting
                    frameRecovery.reset()
                    lastRemoteSequence = 0L
                    probeRequested = false
                    val unfinished = resetTransferProgress()
                    scope.launch { discardDownload(unfinished) }
                    cursorPosition = null
                    cursorShape = null
                    desktopScreens = emptyList()
                    pendingDisplayRestore = selectedDisplayId ?: pendingDisplayRestore
                    selectedDisplayId = null
                    // A new session starts on a fresh transport: the old bitmap is
                    // cropped to a viewport the new session knows nothing about.
                    frame = null
                }
                is SessionEvent.SpiceAgent -> {
                    supportsFileUpload = event.upload && !spiceReadOnly
                    if (!event.upload) cancelSpiceUpload()
                    if (!event.clipboard) {
                        resetClipboard()
                        dismissTyping()
                    }
                    agent = event
                }
                is SessionEvent.ContinuousUpdates -> {
                    liveUpdatesAvailable = true
                    frameUpdateMode = event.mode
                }
                is SessionEvent.Connected -> {
                    connectionProgress.connected(SystemClock.elapsedRealtime())
                    supportsCurtainMode = event.supportsCurtainMode
                    isAppleRemote = event.appleRemote
                    frameUpdateMode = event.frameUpdateMode
                    liveUpdatesAvailable = event.appleRemote
                    audioSupported = if (sunshine) login.attempt.sunshineAudio else event.spiceAudio
                    if (sunshine && !backgroundPaused) playAudio = audioSupported
                    backgroundPaused = false
                    supportsFileUpload = event.fileUpload
                    supportsFileDownload = event.fileDownload
                    status = SessionStatus.Connected
                    desktopWidth = event.width
                    desktopHeight = event.height
                    // The core publishes a whole-framebuffer viewport on connect and
                    // emits the new crop with its first complete frame.
                    frame = null
                    login.accepted()?.let { accepted ->
                        if (!onRemember(accepted.copy(frameUpdatePolicy = frameUpdatePolicy))) {
                            scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.session_remember_failed)) }
                        } else session.loginSaved()
                    }
                    onConnected()
                }
                is SessionEvent.Resized -> {
                    canResizeDesktop = event.canResize
                    if (desktopWidth != event.width || desktopHeight != event.height) {
                        frame = null
                        inputState = inputState.invalidate()
                        held.clear()
                        session.releaseHeldInput()
                        resetDisplayPointer()
                        if (spice) {
                            pendingDisplayRestore = selectedDisplayId ?: pendingDisplayRestore
                            selectedDisplayId = null
                            desktopScreens = emptyList()
                        }
                    }
                    desktopWidth = event.width
                    desktopHeight = event.height
                }
                is SessionEvent.DesktopLayout -> {
                    canResizeDesktop = event.canResize
                    if (desktopWidth != event.width || desktopHeight != event.height) {
                        frame = null
                        inputState = inputState.invalidate()
                        held.clear()
                        session.releaseHeldInput()
                        resetDisplayPointer()
                    }
                    desktopWidth = event.width
                    desktopHeight = event.height
                    val previous = desktopScreens.firstOrNull { it.id == selectedDisplayId }
                    desktopScreens = if (spice) {
                        event.screens.spiceDisplays(desktopWidth, desktopHeight)
                    } else event.screens
                    if (spice && previous != null && previous !in desktopScreens) {
                        held.clear()
                        session.releaseHeldInput()
                        resetDisplayPointer()
                    }
                    displaySwitch.withLock {
                        if (status == SessionStatus.Connected) {
                            val selected = selectedDisplayId
                            val remembered = pendingDisplayRestore
                            if (selected != null && desktopScreens.none { it.id == selected }) {
                                selectedDisplayId = null
                                selectDisplay(null, userInitiated = false)
                            } else if (remembered != null && desktopScreens.any { it.id == remembered }) {
                                selectDisplay(remembered, userInitiated = false)
                            }
                        }
                    }
                }
                is SessionEvent.Cursor -> cursorShape = event
                is SessionEvent.PointerPosition -> {
                    val screen = if (spice) desktopScreens.firstOrNull { it.id == selectedDisplayId } else null
                    cursorPosition = IntOffset(event.x, event.y) - (screen?.origin ?: IntOffset.Zero)
                }
                is SessionEvent.Frame -> {
                    status = SessionStatus.Connected
                    frame = event
                    if (!video) inputState = inputState.suspendInput(false)
                    if (event.fromRemote) {
                        if (lastRemoteSequence == 0L) connectionProgress.receivedRemoteFrame()
                        lastRemoteSequence = event.sequence
                        if (frameRecovery.probing) Log.d("SessionScreen", "Framebuffer recovery received a remote frame")
                        frameRecovery.recordFrame(SystemClock.elapsedRealtime(), canArm = foreground)
                    }
                }
                is SessionEvent.UploadRequest -> {
                    val pending = pendingUpload?.takeIf { !spice && it.handle == event.handle }
                    if (pending != null && uploadJob == null) {
                        uploadJob = scope.launch {
                            val message = try {
                                val names = uploadPickedFiles(
                                    session = session,
                                    handle = event.handle,
                                    destination = event.path,
                                    uris = pending.uris,
                                    resolver = context.contentResolver,
                                    cacheDir = context.cacheDir,
                                ) { name -> uploadLabel = name }
                                sentFiles = names.map { SessionTransferItem(it, event.path) } + sentFiles
                                context.resources.getQuantityString(R.plurals.session_upload_done, names.size, names.size)
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                runCatching { session.cancelTransfer(event.handle) }
                                context.getString(
                                    R.string.session_upload_failed,
                                    error.message ?: error.javaClass.simpleName,
                                )
                            } finally {
                                if (pendingUpload?.handle == event.handle) {
                                    pendingUpload = null
                                    uploadLabel = null
                                    uploadJob = null
                                }
                            }
                            snackbarHostState.showSnackbar(message)
                        }
                    }
                }
                is SessionEvent.TransferProgress -> {
                    if (pendingUpload?.handle == event.handle) event.name?.let { uploadLabel = it }
                }
                is SessionEvent.TransferComplete -> Unit
                is SessionEvent.RemoteClipboard -> {
                    if (!clipboardAvailable()) return@collect
                    val requested = clipboardFetch?.isActive == true
                    clipboardFetch?.cancel()
                    clipboard.receive(event.text, foreground && view.hasWindowFocus(), requested)
                }
                SessionEvent.ClipboardRequest -> shareLocalText()
                is SessionEvent.DownloadProgress -> {
                    if (pendingDownload?.handle == event.handle) {
                        if (downloadProgressHandle != event.handle) {
                            downloadProgressHandle = event.handle
                            downloadBytes = 0L
                            lastDownloadProgressAt = null
                        }
                        if (event.bytes > downloadBytes) {
                            downloadBytes = event.bytes
                            lastDownloadProgressAt = SystemClock.elapsedRealtime()
                        }
                        downloadLabel = buildString {
                            append(
                                event.name
                                    ?: context.getString(R.string.session_download_progress_fallback),
                            )
                            if (event.total > 0) {
                                append(' ')
                                append((event.bytes.toDouble() / event.total * 100).toInt().coerceIn(0, 100))
                                append('%')
                            }
                        }
                    }
                }
                is SessionEvent.DownloadComplete -> {
                    val download = pendingDownload?.takeIf { it.handle == event.handle }
                    if (download != null) {
                        pendingDownload = null
                        downloadLabel = null
                        scope.launch {
                            val items = withContext(Dispatchers.IO) {
                                val saved = if (event.error == null) {
                                    download.root.listFiles().orEmpty().sortedBy { it.name }
                                } else {
                                    emptyList()
                                }
                                if (saved.isEmpty()) download.root.deleteRecursively()
                                saved
                            }
                            if (items.isNotEmpty()) {
                                receivedFiles = items.map {
                                    SessionTransferItem(it.name, download.root.absolutePath, it)
                                } + receivedFiles
                                snackbarHostState.showSnackbar(
                                    context.getString(R.string.session_transfer_download_complete),
                                )
                            } else {
                                snackbarHostState.showSnackbar(
                                    context.getString(
                                        R.string.session_download_failed,
                                        event.error ?: context.getString(R.string.session_transfer_no_downloaded_items),
                                    ),
                                )
                            }
                        }
                    }
                }
                is SessionEvent.DragInfo,
                is SessionEvent.FileTransfer,
                -> Unit
                is SessionEvent.Disconnected -> {
                    backgroundPaused = false
                    dismissTyping()
                    if (sunshine) {
                        keyboardActive = false
                        held.clear()
                        frame = null
                    }
                    connectionProgress.failed(SystemClock.elapsedRealtime())
                    disconnectRequest = null
                    agent = SessionEvent.SpiceAgent()
                    resetClipboard()
                    status = SessionStatus.Disconnected
                    val unfinished = resetTransferProgress()
                    scope.launch { discardDownload(unfinished) }
                    recovery.failed(
                        event.message ?: context.getString(R.string.session_status_disconnected),
                        retryable = !sunshine && !login.usingGuestAccess,
                    )
                }
                is SessionEvent.Failed -> {
                    backgroundPaused = false
                    dismissTyping()
                    connectionProgress.failed(SystemClock.elapsedRealtime())
                    disconnectRequest = null
                    agent = SessionEvent.SpiceAgent()
                    resetClipboard()
                    status = SessionStatus.Failed
                    val unfinished = resetTransferProgress()
                    scope.launch { discardDownload(unfinished) }
                    hpFallback = event.hpFallback
                    hpReenter = event.hpReenter
                    if (video) {
                        keyboardActive = false
                        held.clear()
                        frame = null
                    }
                    login.failed(event.challenge)
                    if (event.challenge == null) recovery.failed(
                        event.reason, event.retryable && !sunshine && !login.usingGuestAccess, event.ticketRejected,
                    )
                }
            }
        }
    }

    DisposableEffect(session, agent.clipboard, clipboardSharing, observing, status, view, foreground) {
        val listener = ClipboardManager.OnPrimaryClipChangedListener { shareLocalText() }
        val listen = viewer == null && clipboardAvailable() && clipboardSharing && !observing &&
            foreground && status == SessionStatus.Connected
        if (listen) manager?.addPrimaryClipChangedListener(listener)
        onDispose { if (listen) manager?.removePrimaryClipChangedListener(listener) }
    }

    fun sendClipboardText(text: String?) {
        if (!clipboardAvailable() || observing || status != SessionStatus.Connected || !foreground || isExiting) return
        val content = text ?: clipboard.localText()
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            if (content.isNullOrEmpty()) {
                snackbarHostState.showSnackbar(context.getString(R.string.session_clipboard_empty))
                return@launch
            }
            try {
                if (clipboardAvailable() && !observing && foreground) session.sendClipboard(content)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                val message = if (!spice && error is ClipboardEncodingException) R.string.session_clipboard_invalid_text
                    else R.string.session_clipboard_send_failed
                snackbarHostState.showSnackbar(context.getString(message))
            }
        }
    }

    fun setClipboardSharing(enabled: Boolean) {
        if (viewer != null || !clipboardAvailable()) return
        clipboard.shared = enabled
        clipboardSharing = enabled
        scope.launch {
            try {
                session.setClipboardSharing(enabled)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                clipboard.shared = false
                clipboardSharing = false
                snackbarHostState.showSnackbar(context.getString(R.string.session_clipboard_settings_failed))
            }
        }
    }

    // A popup owns its own window. Wait for the session to regain focus before
    // requesting the clipboard so an immediate reply can be copied.
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(session, windowFocused) {
        if (!windowFocused) {
            held.clear()
            if (sunshine) {
                inputState = inputState.invalidate()
                taps.cancel()
                twoFingerTaps.cancel()
                session.releaseHeldInput()
            }
        }
    }
    LaunchedEffect(session, typingRequested, windowFocused) {
        if (!typingRequested || !windowFocused || !view.hasWindowFocus()) return@LaunchedEffect
        typingRequested = false
        if (observing || status != SessionStatus.Connected || isExiting || !foreground) return@LaunchedEffect
        val target = session.keyboardInput() ?: return@LaunchedEffect
        val content = runCatching { clipboard.localText() }.getOrNull().orEmpty()
        if (typingIssue(content) == TypingIssue.TooLong) {
            scope.launch {
                snackbarHostState.showSnackbar(context.resources.getQuantityString(R.plurals.session_type_too_long, TYPING_LIMIT, TYPING_LIMIT))
            }
            return@LaunchedEffect
        }
        held.clear()
        keyboardActive = false
        taps.cancel()
        twoFingerTaps.cancel()
        keyboardPreview = KeyboardPreview(content, target, spice)
    }
    LaunchedEffect(session, clipboardSendRequested, windowFocused) {
        if (!clipboardSendRequested || !windowFocused || !view.hasWindowFocus()) return@LaunchedEffect
        clipboardSendRequested = false
        if (status == SessionStatus.Connected && !observing) sendClipboardText(null)
    }
    LaunchedEffect(session, clipboardFetchRequested, windowFocused, showClipboardDialog) {
        if (!clipboardFetchRequested || showClipboardDialog || !windowFocused || !view.hasWindowFocus()) {
            return@LaunchedEffect
        }
        clipboardFetchRequested = false
        if (!clipboardAvailable() || !foreground || status != SessionStatus.Connected) return@LaunchedEffect
        clipboardFetch = scope.launch {
            try {
                if (session.requestClipboard()) {
                    delay(5_000)
                    clipboardFetch = null
                    snackbarHostState.showSnackbar(context.getString(R.string.session_clipboard_no_reply))
                } else if (view.hasWindowFocus() && !clipboard.copyLatest()) {
                    clipboardFetch = null
                    snackbarHostState.showSnackbar(context.getString(R.string.session_clipboard_copy_first))
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                clipboardFetch = null
                snackbarHostState.showSnackbar(context.getString(R.string.session_clipboard_fetch_failed))
            }
        }
    }

    if (session is SunshineRemoteSession) {
        val library = remember(context) { org.scrctl.android.gui.data.ConnectionStore.shared(context) }
        val cards by library.connections.collectAsStateWithLifecycle()
        val card = cards.firstOrNull { it.id == login.attempt.id }
        LaunchedEffect(session, card) {
            if (card == null || login.attempt.sunshineEndpoint != card.sunshineEndpoint) exitSession()
        }
        if (!isExiting && sunshinePrompt != null) SunshineDialog(
            prompt = sunshinePrompt, connection = login.attempt, onDismiss = exitSession,
        )
    }
    if (session is HpRemoteSession) {
        val store = remember(context) { org.scrctl.android.gui.data.ConnectionStore.shared(context) }
        val tunnels by store.tunnels.collectAsStateWithLifecycle()
        LaunchedEffect(session, connection, tunnels) {
            val original = login.attempt
            if (!original.sameEndpoint(connection) || connection.hasInlineTunnel ||
                (original.tunnelId != null && tunnels.none {
                    it.id == original.tunnelId && it.revision == original.hpTunnelRevision
                })) exitSession()
        }
    }
    LaunchedEffect(session) {
        snapshotFlow { foreground }.first { it }
        if (isExiting) return@LaunchedEffect
        session.connect(if (login.usingGuestAccess) MacSessionChoice.Guest else null)
    }

    fun transferActive() = pendingUpload != null || pendingDownload != null ||
        spicePickerTarget != null || hpPicker?.isActive == true

    // A completed background transfer can now release the connection even if no
    // Compose frame is scheduled until the activity becomes visible again.
    LaunchedEffect(session) {
        snapshotFlow { transferActive() }.collect { active ->
            if (!isExiting && activity?.isChangingConfigurations != true) {
                session.setForeground(foreground, active)
            }
        }
    }

    DisposableEffect(lifecycleOwner, session) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    inputState = inputState.invalidate()
                    taps.cancel()
                    twoFingerTaps.cancel()
                    held.clear()
                    session.releaseHeldInput()
                    if (video) keyboardActive = false
                    dismissTyping()
                    clipboardFetchRequested = false
                    clipboardSendRequested = false
                    clipboardFetch?.cancel()
                }
                Lifecycle.Event.ON_STOP -> {
                    foreground = false
                    if (isExiting || activity?.isChangingConfigurations == true) return@LifecycleEventObserver
                    frameRecovery.suspendWatching()
                    probeRequested = false
                    session.setForeground(false, transferActive())
                    scope.launch { session.checkpointPreview() }
                }
                Lifecycle.Event.ON_START -> {
                    foreground = true
                    if (!isExiting) session.setForeground(true, transferActive())
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(session) {
        onDispose { held.clear(); session.close() }
    }

    fun retry(manual: Boolean) {
        if (!manual && login.usingGuestAccess) return
        if (isExiting || !foreground || needsMacSessionChoice || login.challenge != null || !recovery.takeRetry(manual)) return
        connectionProgress.start(login.usingGuestAccess, SystemClock.elapsedRealtime())
        status = SessionStatus.Connecting
        scope.launch { session.reconnect() }
    }

    LaunchedEffect(context, session) {
        sessionNetworkPaths(context).collect { path ->
            val previous = networkPath
            networkPath = path
            if (previous != null && previous != path && path.available &&
                foreground && status == SessionStatus.Connected
            ) {
                probeRequested = true
            }
        }
    }

    LaunchedEffect(session, status, foreground, isExiting, disconnectRequest, login.usingGuestAccess) {
        // SPICE pushes damage and cannot answer RFB refresh probes. A quiet desktop
        // must not start the stale-transport recovery timer.
        if (video || spice || status != SessionStatus.Connected || !foreground || isExiting ||
            disconnectRequest != null || login.usingGuestAccess
        ) {
            if (frameRecovery.probing) probeRequested = true
            frameRecovery.suspendWatching()
            return@LaunchedEffect
        }
        coroutineScope {
            var refresh: Job? = null
            while (status == SessionStatus.Connected && foreground && !isExiting && disconnectRequest == null) {
                val uploadProgress = pendingUpload?.handle?.let(session::lastUploadProgressAt)
                val downloadProgress = if (pendingDownload?.handle == downloadProgressHandle) lastDownloadProgressAt else null
                val latestTransferProgress = maxOf(uploadProgress ?: 0L, downloadProgress ?: 0L)
                when (frameRecovery.check(
                    now = SystemClock.elapsedRealtime(),
                    inputAt = session.lastUserInputAt,
                    pathCheck = probeRequested,
                    transferProgressAt = latestTransferProgress,
                )) {
                    FrameRecoveryAction.Probe -> {
                        probeRequested = false
                        Log.d("SessionScreen", "Requesting a framebuffer recovery frame")
                        refresh?.cancel()
                        refresh = launch {
                            try {
                                session.requestRecoveryFrame()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                Log.d("SessionScreen", "Framebuffer recovery request failed", error)
                            }
                        }
                    }
                    FrameRecoveryAction.Expired -> {
                        refresh?.cancel()
                        val detached = session.failStalledTransport(lastRemoteSequence) {
                            foreground && !isExiting && disconnectRequest == null && frameRecovery.probing
                        }
                        if (detached) {
                            Log.i("SessionScreen", "Framebuffer recovery timed out")
                            return@coroutineScope
                        }
                    }
                    null -> if (!frameRecovery.probing) refresh?.cancel()
                }
                delay(500)
            }
        }
    }

    // Leaving the foreground, losing the network, cancelling, or entering authentication cancels the timer.
    val networkAvailable = networkPath?.available != false
    LaunchedEffect(session, recovery.failure, foreground, isExiting, needsMacSessionChoice, login.challenge, networkAvailable) {
        if (!foreground || isExiting || needsMacSessionChoice || login.challenge != null || !networkAvailable) return@LaunchedEffect
        recovery.nextDelayMillis?.let {
            delay(it)
            retry(manual = false)
        }
    }
    LaunchedEffect(session, status, frame != null) {
        if (status == SessionStatus.Connected && frame != null) {
            delay(SESSION_RECOVERY_DEADLINE_MS + 10_000)
            recovery.stable()
        }
    }

    if (!isExiting && !needsMacSessionChoice && login.challenge == null) recovery.failure?.let { failure ->
        AlertDialog(
            onDismissRequest = exitSession,
            title = {
                Text(stringResource(
                    if (connectionProgress.lastWait != null) R.string.session_status_error
                    else R.string.session_status_disconnected,
                ))
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(failure.message)
                    if (hpFallback && session is HpRemoteSession) {
                        TextButton(onClick = {
                            session.use1080()
                            hpFallback = false
                            retry(manual = true)
                        }) { Text(stringResource(R.string.hp_once_1080)) }
                    }
                    if (hpReenter) {
                        TextButton(onClick = {
                            login.failed(CredentialChallenge.MissingPassword)
                        }) { Text(stringResource(R.string.hp_reenter)) }
                    }
                    if (recovery.singleUseViewer) Text(stringResource(R.string.spice_file_replace))
                    connectionProgress.lastWait?.let {
                        Text(stringResource(R.string.session_last_stage, stringResource(it.stage.titleRes), it.seconds))
                    }
                    recovery.nextDelayMillis?.let {
                        Text(stringResource(R.string.session_retry_in, it / 1000))
                    }
                }
            },
            confirmButton = {
                if (!failure.canReconnect) {
                    TextButton(onClick = exitSession) { Text(stringResource(android.R.string.ok)) }
                } else {
                    TextButton(onClick = { retry(manual = true) }) { Text(stringResource(R.string.session_reconnect)) }
                }
            },
            dismissButton = {
                if (failure.canReconnect) TextButton(onClick = exitSession) { Text(stringResource(R.string.library_cancel)) }
            },
        )
    }

    login.challenge?.let { required ->
        if (login.attempt.isProxmox) ProxmoxLoginDialog(
            account = login.attempt.proxmoxAccount.copy(
                tunnelRevision = org.scrctl.android.gui.data.ConnectionStore.shared(context)
                    .tunnels.value.singleOrNull { it.id == login.attempt.tunnelId }?.revision,
            ),
            initialPassword = login.attempt.proxmoxPassword,
            expired = required == CredentialChallenge.Rejected,
            onCancel = exitSession,
            onAuthenticated = { secret, revision ->
                if (secret != login.attempt.proxmoxPassword &&
                    !org.scrctl.android.gui.data.ConnectionStore.shared(context)
                        .saveProxmoxLogin(login.attempt, secret, revision)) {
                    scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.session_remember_failed)) }
                }
                login.proxmoxAuthenticated(secret)
                status = SessionStatus.Connecting
            },
        ) else CredentialDialog(
            challenge = required,
            endpoint = connection.address,
            host = connection.host,
            initialUsername = login.attempt.username,
            highPerformance = hp,
            initiallyRemember = login.rememberLogin || (hp && connection.hpPassword.isNotEmpty()),
            onCancel = exitSession,
            onRequestPermission = {
                if (login.requestGuestAccess()) {
                    connectionProgress.start(guest = true, now = SystemClock.elapsedRealtime())
                    status = SessionStatus.Connecting
                    scope.launch { session.connect(MacSessionChoice.Guest) }
                }
            },
            onSubmit = { username, password, remember ->
                if (hp && !remember && connection.hpPassword.isNotEmpty() &&
                    !onRemember(connection.copy(hpPassword = ""))) {
                    scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.session_remember_failed)) }
                    return@CredentialDialog
                }
                login.retry(username, password, remember)
                status = SessionStatus.Connecting
            },
        )
    }

    // SPICE keeps one desktop surface. Only rendering and pointing use local coordinates.
    val localDisplay = if (spice) desktopScreens.firstOrNull { it.id == selectedDisplayId } else null
    val remoteWidth = localDisplay?.width ?: desktopWidth
    val remoteHeight = localDisplay?.height ?: desktopHeight
    val touchSession = remember(session, localDisplay) {
        if (localDisplay == null) session else LocalPointerSession(session, localDisplay)
    }
    LaunchedEffect(remoteWidth, remoteHeight, localDisplay) {
        zoom = 1f
        if (!trackpadMode) pan = Offset.Zero
    }

    val wait = connectionProgress.waiting
    val waitingForScreen = status == SessionStatus.Connecting ||
        (status == SessionStatus.Connected && wait != null)
    val showControls = !waitingForScreen && chromeVisible && (!video || status == SessionStatus.Connected)

    val sendKeysym: (Int) -> Unit = { keysym ->
        if (!inputState.suspended && !observing && status == SessionStatus.Connected) {
            session.sendKey(keysym, true)
            session.sendKey(keysym, false)
            held.consume()
        }
    }

    val selectQuality: (QualityPreset) -> Unit = { preset ->
        if (preset != quality && status == SessionStatus.Connected && !changingQuality) {
            changingQuality = true
            scope.launch {
                try {
                    session.setQuality(preset)
                    onQualityChange(preset)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    changingQuality = false
                    snackbarHostState.showSnackbar(context.getString(R.string.session_quality_failed))
                } finally {
                    changingQuality = false
                }
            }
        }
    }

    val selectFrameUpdatePolicy: (FrameUpdatePolicy) -> Unit = { policy ->
        if (policy != frameUpdatePolicy && status == SessionStatus.Connected && !changingFrameMode) {
            changingFrameMode = true
            scope.launch {
                try {
                    val mode = session.setFrameUpdatePolicy(policy)
                    if (isAppleRemote) frameUpdateMode = mode
                    frameUpdatePolicy = policy
                    onFrameUpdatePolicyChange(policy)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    snackbarHostState.showSnackbar(context.getString(R.string.frame_update_failed))
                } finally {
                    changingFrameMode = false
                }
            }
        }
    }

    // Fit against stable system bounds. The IME only changes the visible crop.
    val canvasInsets = if (atFit) fittedInsets
        else WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val reservedFraction by animateFloatAsState(
        targetValue = if (atFit) 0f else 1f,
        animationSpec = tween(200),
        label = "Canvas toolbar clearance",
    )
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(SessionBackdrop)
            // Changing the gesture bounds restarts remoteTouchInput. Defer it until release.
            .pointerInput(viewport) {
                try {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            if (event.changes.none { it.pressed }) pinchStartedAtFit = null
                            else if (pinchStartedAtFit == null && event.changes.count { it.pressed } >= 2) {
                                pinchStartedAtFit = viewport.zoom <= ZOOM_ACTIVE_EPSILON
                            }
                        }
                    }
                } finally {
                    pinchStartedAtFit = null
                }
            }
            .windowInsetsPadding(canvasInsets),
    ) {
        val aspect = if (remoteWidth > 0 && remoteHeight > 0) {
            remoteWidth.toFloat() / remoteHeight.toFloat()
        } else {
            // Unknown until Connected; keep layout valid (NaN aspectRatio crashes).
            16f / 9f
        }
        val density = LocalDensity.current
        val verticalToolbar = dock.vertical
        val controlBounds = IntSize(constraints.maxWidth, constraints.maxHeight)
        val reserveToolbar = showControls
        val referenceSide = if (reserveToolbar && verticalToolbar) {
            ToolbarThickness.coerceAtMost((maxWidth - 1.dp).coerceAtLeast(0.dp)) * reservedFraction
        } else 0.dp
        val referenceBottom = if (reserveToolbar && !verticalToolbar) {
            ToolbarThickness.coerceAtMost((maxHeight - 1.dp).coerceAtLeast(0.dp)) * reservedFraction
        } else 0.dp
        val imeOverlap = (WindowInsets.ime.getBottom(density) - canvasInsets.getBottom(density)).coerceAtLeast(0)
        val typing = keyboardActive || imeOverlap > 0
        val sideInset = if (typing) 0.dp else referenceSide
        val bottomInset = if (typing) {
            val bar = if (keyboardActive) keyboardBarHeight else 0
            with(density) { (imeOverlap + bar).toDp() }.coerceAtMost((maxHeight - 1.dp).coerceAtLeast(0.dp))
        } else referenceBottom
        val leftGap = if (dock == ToolbarDock.Left) sideInset else 0.dp
        val topGap = if (!typing && dock == ToolbarDock.Top) bottomInset else 0.dp
        val canvasHeight = maxHeight - bottomInset
        val availableWidth = maxWidth - sideInset
        val referenceWidth = (maxWidth - referenceSide).value
        val referenceHeight = (maxHeight - referenceBottom).value
        val fitWidth = min(referenceWidth, referenceHeight * aspect)
        val canvasWidth = fitWidth.dp
        val fillWidth = max(referenceWidth, referenceHeight * aspect)
        val fillZoom = if (fitWidth > 0f) fillWidth / fitWidth else 1f
        val (minimumZoom, actualSizeZoom, zoomLimit) = sessionZoomBounds(
            fitWidth, fitWidth, remoteWidth, connection.remoteScalePercent,
        )
        val maximumZoom = maxOf(zoomLimit, fillZoom, minimumZoom * 2f)
        val safeDrawing = canvasInsets
        val layoutDirection = LocalLayoutDirection.current

        // Keep a local crop around the visible region, and ask for a
        // sampling density that matches the current zoom. Debounce resampling
        // while a pinch or pan is still in progress.
        val canvasPixelWidth = with(density) { canvasWidth.toPx() }
        val canvasPixelHeight = canvasPixelWidth / aspect
        val screenPixelWidth = with(density) { availableWidth.toPx() }
        val screenPixelHeight = with(density) { canvasHeight.toPx() }
        val screenSizePx = IntSize(
            screenPixelWidth.roundToInt(),
            screenPixelHeight.roundToInt(),
        )
        val resizeBlock = resolutionDisabledReason(
            connected = status == SessionStatus.Connected && !isExiting,
            observing = observing || spiceReadOnly,
            spice = spice,
            supported = if (spice) agent.resize else canResizeDesktop,
            spiceLayoutAllowed = resolution.spiceLayoutAllowed,
            appleRemote = isAppleRemote,
            displayCount = desktopScreens.size,
        )
        RemoteResolutionControl(
            session = session,
            state = resolution,
            enabled = resizeBlock == null,
            active = foreground && !keyboardActive,
            window = screenSizePx,
            current = IntSize(desktopWidth, desktopHeight),
            onUnconfirmed = { snackbarHostState.showSnackbar(context.getString(R.string.resolution_unconfirmed)) },
        )
        val bandSizePx = IntSize(
            canvasPixelWidth.roundToInt(),
            canvasPixelHeight.roundToInt(),
        )
        // Express the full rendering area in the safe gesture space.
        val renderBounds = Rect(
            left = -safeDrawing.getLeft(density, layoutDirection) - with(density) { leftGap.toPx() },
            top = -safeDrawing.getTop(density) - with(density) { topGap.toPx() },
            right = screenSizePx.width + with(density) { (sideInset - leftGap).toPx() } +
                safeDrawing.getRight(density, layoutDirection),
            bottom = screenSizePx.height + with(density) { (bottomInset - topGap).toPx() } +
                safeDrawing.getBottom(density),
        )
        val centeredTrackpad = trackpadMode && !observing
        val applyZoom: (Float) -> Unit = { target ->
            viewport.stopRecentering()
            zoom = target.coerceIn(minimumZoom, maximumZoom)
            if (centeredTrackpad) viewport.startRecentering(bandSizePx, screenSizePx) else pan = Offset.Zero
        }

        // Direct touch only moves once when the visible area changes. Hybrid
        // also follows subsequent pointer moves without changing tap semantics.
        val followPosition = if (typing && pointerMode == SessionPointerMode.Hybrid) cursorPosition else null
        LaunchedEffect(typing, followPosition, bandSizePx, screenSizePx, centeredTrackpad, minimumZoom, maximumZoom, remoteWidth, remoteHeight) {
            viewport.stopRecentering()
            zoom = zoom.coerceIn(minimumZoom, maximumZoom)
            if (typing && !observing && remoteWidth > 0 && remoteHeight > 0) {
                val (x, y) = pointerMemory.resolve(remoteWidth, remoteHeight)
                val pointer = if (centeredTrackpad) trackpadPosition
                    else Offset(x.toFloat() / remoteWidth, y.toFloat() / remoteHeight)
                pan = trackpadPan(pointer, zoom, bandSizePx, screenSizePx)
            } else if (centeredTrackpad) {
                viewport.startRecentering(bandSizePx, screenSizePx)
            } else {
                pan = if (zoom <= minimumZoom * ZOOM_ACTIVE_EPSILON) Offset.Zero
                    else clampPan(pan, zoom, bandSizePx, screenSizePx)
            }
        }
        val selectPointerMode: (SessionPointerMode) -> Unit = { next ->
            viewport.stopRecentering()
            pointerMode = next
            onPointerModeChanged(next)
            if (next == SessionPointerMode.Trackpad && remoteWidth > 0 && remoteHeight > 0) {
                val (x, y) = pointerMemory.resolve(remoteWidth, remoteHeight)
                trackpadPosition = Offset(x.toFloat() / remoteWidth, y.toFloat() / remoteHeight)
            }
        }
        LaunchedEffect(
            session,
            status,
            selectedDisplayId,
            desktopScreens,
            frame != null,
            remoteWidth,
            remoteHeight,
            canvasPixelWidth,
            canvasPixelHeight,
            screenSizePx,
            renderBounds,
        ) {
            if (status != SessionStatus.Connected ||
                remoteWidth <= 1 || remoteHeight <= 1 || canvasPixelWidth < 1f
            ) {
                return@LaunchedEffect
            }
            if (frame == null || sunshine) return@LaunchedEffect
            // Keep up with sustained pans, coalescing intermediate positions
            // without losing the final viewport when the gesture stops.
            snapshotFlow { zoom to pan }.conflate().collect { (currentZoom, currentPan) ->
                val rect = visibleServerRect(
                    zoom = currentZoom,
                    pan = currentPan,
                    bandWidth = canvasPixelWidth,
                    bandHeight = canvasPixelHeight,
                    screen = screenSizePx,
                    renderBounds = renderBounds,
                    serverWidth = remoteWidth,
                    serverHeight = remoteHeight,
                )
                session.setViewport(
                    rect[0] + (localDisplay?.x ?: 0),
                    rect[1] + (localDisplay?.y ?: 0),
                    rect[2],
                    rect[3],
                    renderBounds.width.roundToInt(),
                )
                delay(VIEWPORT_SETTLE_MS)
            }
        }

        if (!observing) {
            HiddenKeyboardField(
                remoteIME = hp && !hpLocalIME,
                enabled = keyboardActive,
                focusRequester = focusRequester,
                allowCommit = { text ->
                    when {
                        status != SessionStatus.Connected || isExiting || observing || inputState.suspended || !foreground -> false
                        session is SunshineRemoteSession && held.active == 0 && text.isNotEmpty() &&
                            text !in listOf("\n", "\r", "\t") -> {
                            if (!session.sendText(text)) scope.launch {
                                snackbarHostState.showSnackbar(context.getString(R.string.sunshine_input_failed))
                            }
                            false
                        }
                        hp && hpLocalIME && text.isNotEmpty() && text !in listOf("\n", "\r", "\t") &&
                            (held.active == 0 || !supportsSpiceKeys(text)) -> {
                            val sent = held.active == 0 && (session as? HpRemoteSession)?.pasteCommit(text) == true
                            held.clear()
                            if (!sent) scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.hp_commit_failed)) }
                            false
                        }
                        hp && !supportsSpiceKeys(text) -> {
                            held.clear()
                            scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.hp_key_unsupported)) }
                            false
                        }
                        !spice || supportsSpiceKeys(text) -> true
                        else -> {
                            // SPICE only sends scan codes. Offer an explicit clipboard transfer,
                            // never automatic paste or a partially typed mixed-script command.
                            held.clear()
                            keyboardActive = false
                            if (clipboardAvailable()) clipboardDraft = text
                            else scope.launch {
                                snackbarHostState.showSnackbar(context.getString(R.string.spice_keyboard_unsupported))
                            }
                            false
                        }
                    }
                },
                onCodePoint = { code -> sendKeysym(x11Keysym(code)) },
                onBackspace = { sendKeysym(KEY_BACKSPACE) },
                onFocusChange = { focused -> if (!focused) keyboardActive = false },
                modifier = Modifier.align(Alignment.TopStart),
            )
        }

        val zoomed = zoom > minimumZoom * ZOOM_ACTIVE_EPSILON
        val zoomEnabled = connection.zoomEnabled
        Box(
            modifier = Modifier
                .fillMaxSize()
                .absolutePadding(leftGap, topGap, sideInset - leftGap, bottomInset - topGap)
                .sunshineHardware(
                    (session as? SunshineRemoteSession)?.takeIf {
                        !observing && status == SessionStatus.Connected && !isExiting
                    },
                    inputState.generation, foreground && windowFocused && !inputState.suspended && frame != null,
                    !keyboardActive, screenSizePx, bandSizePx,
                    remoteWidth, remoteHeight, viewport, trackPointer,
                )
                // Gesture coordinates use the safe layout. The desktop draw
                // can overflow it into the remaining window area.
                .remoteTouchInput(
                    touchSession, held, viewport, remoteWidth, remoteHeight, pointerMode, zoomEnabled,
                    observing || frame == null || inputState.suspended, inputState.generation, isAppleRemote, gestureSettings, desktopScreens, selectedDisplayId,
                    screenSizePx, bandSizePx, minimumZoom, maximumZoom,
                    scope, pointerMemory, taps, twoFingerTaps, trackPointer,
                    onWheelPosition = { cursorPosition = it },
                    onPressIndicator = { pressIndicator = it },
                    onToggleChrome = { chromeVisible = !chromeVisible },
                ),
        ) {
            RemoteSessionCanvas(
                viewport = viewport,
                frame = { frame },
                bandSizePx = bandSizePx,
                remoteWidth = remoteWidth,
                remoteHeight = remoteHeight,
                localDisplay = localDisplay,
                zoomed = zoomed,
                showRemoteCursor = showRemoteCursor && (!observing || spice),
                centeredTrackpad = centeredTrackpad,
                cursorPosition = { cursorPosition },
                cursorShape = { cursorShape },
                presentationMeter = presentationMeter,
                video = session.takeIf { it is HpRemoteSession || it is SunshineRemoteSession },
                vulkan = (session as? UniFfiRemoteSession)?.takeIf { it.usesVulkanTexture(localDisplay) },
            )
        }

        if (waitingForScreen && wait != null && login.challenge == null && sunshinePrompt == null && !isExiting) {
            SessionConnectingCard(
                wait = wait,
                endpoint = connection.address,
                onCancel = exitSession,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        pressIndicator?.let { indicator ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset {
                        val position = if (centeredTrackpad) viewport.trackpadPointOnCanvas(bandSizePx, screenSizePx) else indicator.position
                        IntOffset(
                            (position.x - 11.dp.roundToPx()).roundToInt(),
                            (position.y - 11.dp.roundToPx()).roundToInt(),
                        )
                    }
                    .size(22.dp)
                    .shadow(8.dp, CircleShape)
                    .background(indicator.color.copy(alpha = 0.9f), CircleShape)
                    .border(2.dp, Color.White.copy(alpha = 0.85f), CircleShape),
            )
        }

        if ((showDiagnostics || showTraffic) && status == SessionStatus.Connected && foreground) {
            Column(Modifier.align(Alignment.TopStart).padding(8.dp)) {
                if (showTraffic) TrafficPanel(session, false, Modifier.padding(bottom = 4.dp), session::trafficBytes)
                if (showDiagnostics) SessionDiagnosticsPanel(session, presentationMeter, Modifier)
            }
        }

        val transferLabels = listOfNotNull(uploadLabel, downloadLabel)
        if (transferLabels.isNotEmpty()) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(12.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = transferLabels.joinToString("\n"),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (spice && pendingUpload != null) {
                        TextButton(onClick = ::cancelSpiceUpload) { Text(stringResource(android.R.string.cancel)) }
                    }
                }
            }
        }

        if (keyboardActive) {
            SessionKeyboardBar(
                localIME = hpLocalIME,
                onToggleIME = if (hp) ({
                    held.clear()
                    hpLocalIME = !hpLocalIME
                    if (hpLocalIME) scope.launch {
                        snackbarHostState.showSnackbar(context.getString(R.string.hp_local_note))
                    }
                }) else null,
                onSwitchInput = if (hp && !hpLocalIME) ({
                    held.clear()
                    if (foreground && !observing && !inputState.suspended && !isExiting && status == SessionStatus.Connected) {
                        sendChord(' '.code, listOf(KEY_CONTROL), session::sendKey)
                    }
                }) else null,
                held = held,
                onKey = { keysym, _ -> sendKeysym(keysym) },
                onHideKeyboard = { keyboardActive = false },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .onSizeChanged { keyboardBarHeight = it.height }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        } else if (showControls) {
            SessionToolbar(
                highPerformance = hp,
                sunshine = sunshine,
                onRefreshPicture = { (session as? HpRemoteSession)?.refreshPicture() },
                toolbarItems = toolbarItems,
                spice = spice,
                spiceReadOnly = spiceReadOnly,
                platform = if (isAppleRemote) RemotePlatform.MacOS else connection.platform,
                onCommand = { command ->
                    if (!observing && !inputState.suspended && status == SessionStatus.Connected) {
                        held.clear()
                        sendChord(command.keysym, command.modifiers, session::sendKey)
                    }
                },
                observing = observing,
                onObserveModeChange = toggleObserveMode,
                quality = quality,
                changingQuality = changingQuality,
                onQualitySelected = selectQuality,
                frameUpdatePolicy = frameUpdatePolicy,
                frameUpdateMode = frameUpdateMode,
                liveUpdatesAvailable = liveUpdatesAvailable,
                changingFrameMode = changingFrameMode,
                onFrameUpdatePolicySelected = selectFrameUpdatePolicy,
                isFullscreen = atFit,
                showTraffic = showTraffic, onTraffic = { showTraffic = !showTraffic },
                showDiagnostics = showDiagnostics,
                onToggleDiagnostics = { showDiagnostics = !showDiagnostics },
                pointerMode = pointerMode,
                scrollSettings = gestureSettings,
                onScrollSettings = { gestureSettings = it },
                onPointerModeSelected = selectPointerMode,
                vertical = (previewDock ?: dock).vertical,
                // A pending request disables the menu only. Keep its response handler active.
                resolutionBlock = resizeBlock ?: if (resolution.busy) R.string.resolution_busy else null,
                onResolution = { resolution.visible = true },
                onFit = { applyZoom(minimumZoom) },
                onFill = { applyZoom(fillZoom) },
                onActualSize = if (remoteWidth > 0) {{ applyZoom(actualSizeZoom) }} else null,
                displays = desktopScreens,
                supportsCurtainMode = status == SessionStatus.Connected && supportsCurtainMode,
                onCurtainRequest = { enabled ->
                    scope.launch {
                        runCatching { session.requestCurtainMode(enabled) }.onFailure { error ->
                            snackbarHostState.showSnackbar(error.message ?: context.getString(R.string.session_curtain_error))
                        }
                    }
                },
                selectedDisplayId = selectedDisplayId,
                onSelectDisplay = { id ->
                    scope.launch {
                        displaySwitch.withLock {
                            if (status == SessionStatus.Connected &&
                                (id == null || desktopScreens.any { it.id == id })
                            ) {
                                pendingDisplayRestore = null
                                selectDisplay(id, userInitiated = true)
                            }
                        }
                    }
                },
                onKeyboard = { keyboardActive = true },
                connected = status == SessionStatus.Connected,
                clipboardSharing = clipboardSharing,
                clipboardAvailable = clipboardAvailable(),
                manualClipboardOnly = viewer != null,
                onClipboardSharingChange = ::setClipboardSharing,
                onSendClipboard = { clipboardSendRequested = true },
                onTypeClipboard = { typingRequested = true },
                onCopyClipboard = {
                    clipboardFetch?.cancel()
                    clipboardFetchRequested = true
                },
                onComposeClipboardText = { clipboardDraft = "" },
                macTarget = !spice && (isAppleRemote || connection.platform == RemotePlatform.MacOS),
                onHotCorner = { x, y ->
                    if (!observing && !inputState.suspended && status == SessionStatus.Connected && remoteWidth > 0 && remoteHeight > 0) {
                        viewport.stopRecentering()
                        val px = (x * remoteWidth).roundToInt().coerceIn(0, remoteWidth - 1)
                        val py = (y * remoteHeight).roundToInt().coerceIn(0, remoteHeight - 1)
                        trackPointer(px, py)
                        if (centeredTrackpad) {
                            trackpadPosition = Offset(x, y)
                            viewport.startRecentering(bandSizePx, screenSizePx)
                        }
                        touchSession.sendPointer(px, py, 0)
                    }
                },
                audioSupported = audioSupported,
                playAudio = playAudio,
                onTogglePlayback = { playAudio = !playAudio },
                supportsFileUpload = supportsFileUpload,
                supportsFileDownload = supportsFileDownload,
                onUpload = {
                    if (spice) {
                        session.spiceUploadTarget()?.let {
                            spicePickerTarget = it
                            spiceFilePicker.launch(arrayOf("*/*"))
                        }
                    } else if (session is HpRemoteSession) {
                        val token = session.beginUploadPicker { hpPicker = null }
                        if (token == null) {
                            scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.session_transfer_open_failed)) }
                        } else {
                            hpPicker = token
                            try {
                                sendFilePicker.launch(arrayOf("*/*"))
                            } catch (_: android.content.ActivityNotFoundException) {
                                session.finishUploadPicker(token)
                                hpPicker = null
                                scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.session_transfer_open_failed)) }
                            }
                        }
                    } else sendFilePicker.launch(arrayOf("*/*"))
                },
                onDownload = { showDownloadDialog = true },
                canUpload = status == SessionStatus.Connected && pendingUpload == null && spicePickerTarget == null,
                canDownload = status == SessionStatus.Connected && pendingDownload == null,
                onShowFileTransfers = { showFileTransfers = true },
                onScreenshot = {
                    val currentFrame = frame
                    captureScreenshot(context, scope, snackbarHostState) {
                        currentFrame?.bitmap?.copy(Bitmap.Config.ARGB_8888, false) ?:
                            (session as? HpRemoteSession)?.screenshotBitmap() ?:
                            (session as? SunshineRemoteSession)?.screenshotBitmap() ?:
                            (session as? UniFfiRemoteSession)?.screenshotBitmap()
                    }
                },
                onToggleFullscreen = {
                    applyZoom(if (atFit) minimumZoom * 2f else minimumZoom)
                    if (atFit && !observing && remoteWidth > 0 && remoteHeight > 0) {
                        val (x, y) = pointerMemory.resolve(remoteWidth, remoteHeight)
                        val pointer = if (centeredTrackpad) trackpadPosition
                            else Offset(x.toFloat() / remoteWidth, y.toFloat() / remoteHeight)
                        pan = trackpadPan(pointer, zoom, bandSizePx, screenSizePx)
                    }
                },
                onHideChrome = { chromeVisible = false },
                onDisconnect = requestExit,
                modifier = Modifier
                    .align(AbsoluteAlignment.TopLeft)
                    .draggableControl(controlBounds, when (dock) {
                        ToolbarDock.Top -> Offset(.5f, 0f)
                        ToolbarDock.Bottom -> Offset(.5f, 1f)
                        ToolbarDock.Left -> Offset(0f, .5f)
                        ToolbarDock.Right -> Offset(1f, .5f)
                    }, onPreview = { point ->
                        val bounds = Offset(controlBounds.width.toFloat(), controlBounds.height.toFloat())
                        previewDock = point?.let {
                            with(density) { (previewDock ?: dock).preview(it, bounds, 88.dp.toPx(), 16.dp.toPx()) }
                        }
                    }) { point, travel, _ ->
                        val bounds = Offset(controlBounds.width.toFloat(), controlBounds.height.toFloat())
                        val end = point + (bounds - travel) / 2f
                        val nearest = nearestDock(end, bounds)
                        val edge = minOf(end.x, end.y, bounds.x - end.x, bounds.y - end.y)
                        settings.setToolbarDock(if (edge <= with(density) { 88.dp.toPx() }) previewDock ?: nearest else nearest)
                    }
                    .padding(8.dp)
                    .touchBarrier(),
            )
        } else if (!waitingForScreen && (!video || status == SessionStatus.Connected)) {
            ChromeRestoreButton(
                onClick = { chromeVisible = true },
                modifier = Modifier
                    .align(AbsoluteAlignment.TopLeft)
                    .draggableControl(controlBounds, restore) { point, travel, threshold ->
                        restore = restoreAnchor(point, travel, threshold)
                        settings.setRestorePosition(restore.x, restore.y)
                    }
                    .padding(12.dp),
            )
        }


        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(start = 16.dp, end = 16.dp, bottom = if (chromeVisible && !keyboardActive) 88.dp else 76.dp),
        )
    }

    disconnectRequest?.let { request ->
        AlertDialog(
            onDismissRequest = { disconnectRequest = null },
            title = {
                Text(stringResource(if (request.interruptsTransfers) R.string.session_transfer_in_progress else R.string.session_disconnect))
            },
            text = {
                Column {
                    if (request.action != DisconnectAction.None) {
                        Text(stringResource(R.string.disconnect_action_confirmation, stringResource(request.action.title)))
                    }
                    if (request.interruptsTransfers) Text(stringResource(R.string.session_transfer_disconnect_warning))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (disconnectRequest === request && !isExiting) {
                        disconnectRequest = null
                        taps.cancel()
                        twoFingerTaps.cancel()
                        request.sendConfirmedAction(
                            currentConnection, status == SessionStatus.Connected && !observing, desktopWidth, desktopHeight,
                            session::releaseHeldInput, session::sendPointer, session::sendKey,
                        )
                        exitSession()
                    }
                }) {
                    Text(stringResource(R.string.session_disconnect))
                }
            },
            dismissButton = {
                TextButton(onClick = { disconnectRequest = null }) {
                    Text(stringResource(R.string.library_cancel))
                }
            },
        )
    }

    if (showFileTransfers) {
        SessionFileTransfers(
            receivedFiles = receivedFiles,
            sentFiles = sentFiles,
            onDismiss = { showFileTransfers = false },
        )
    }

    if (showDownloadDialog) {
        DownloadDialog(
            onDismiss = { showDownloadDialog = false },
            onDownload = { path ->
                showDownloadDialog = false
                if (supportsFileDownload && pendingDownload == null && status == SessionStatus.Connected) {
                    val folder = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                        ?: File(context.filesDir, "downloads")
                    val root = File(folder, "transfers/${UUID.randomUUID()}")
                    val handle = session.nextTransferHandle()
                    pendingDownload = PendingDownload(handle, root)
                    downloadLabel = context.getString(R.string.session_download_preparing)
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                check(root.mkdirs()) {
                                    context.getString(R.string.session_transfer_create_folder_failed)
                                }
                            }
                            if (pendingDownload?.handle != handle) {
                                discardDownload(PendingDownload(handle, root))
                                return@launch
                            }
                            session.startDownload(handle, path, root.absolutePath)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            if (pendingDownload?.handle == handle) {
                                pendingDownload = null
                                downloadLabel = null
                                discardDownload(PendingDownload(handle, root))
                                snackbarHostState.showSnackbar(
                                    context.getString(
                                        R.string.session_download_failed,
                                        error.message ?: error.javaClass.simpleName,
                                    ),
                                )
                            }
                        }
                    }
                }
            },
        )
    }

    if (needsMacSessionChoice) {
        fun select(choice: MacSessionChoice) {
            needsMacSessionChoice = false
            scope.launch { session.connect(choice) }
        }
        AlertDialog(
            onDismissRequest = exitSession,
            title = { Text(stringResource(R.string.session_mac_choice_title)) },
            text = { Text(stringResource(R.string.session_mac_choice_hint)) },
            confirmButton = {
                Column {
                    TextButton(onClick = { select(MacSessionChoice.Personal) }) {
                        Text(stringResource(R.string.session_mac_personal))
                    }
                    TextButton(onClick = { select(MacSessionChoice.Share) }) {
                        Text(stringResource(R.string.session_mac_share))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = exitSession) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }

    if (!observing && !isExiting && foreground && status == SessionStatus.Connected) {
        keyboardPreview?.let { KeyboardTypingDialog(it, onDismiss = ::dismissTyping) }
    }
    if (clipboardAvailable() && !observing && showClipboardDialog && status == SessionStatus.Connected) {
        ClipboardComposeDialog(
            initial = clipboardDraft.orEmpty(),
            spice = spice,
            onDismiss = { clipboardDraft = null },
            onSend = { text ->
                clipboardDraft = null
                sendClipboardText(text)
            },
        )
    }
}

@Composable
private fun ToolbarButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    IconButton(enabled = enabled, onClick = onClick) {
        Icon(imageVector = icon, contentDescription = label)
    }
}

/**
 * Invisible input field that feeds hardware and IME keystrokes to the remote. The
 * leading zero-width space keeps the field non-empty, so Backspace is observable even
 * when the user has not typed anything yet. Composing regions are not forwarded; only
 * committed text is, which keeps CJK IMEs from streaming pinyin letters to the host.
 */
@Composable
private fun HiddenKeyboardField(
    remoteIME: Boolean,
    enabled: Boolean,
    focusRequester: FocusRequester,
    allowCommit: (String) -> Boolean,
    onCodePoint: (Int) -> Unit,
    onBackspace: () -> Unit,
    onFocusChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val buffer = remember(enabled, remoteIME) { RemoteKeyboardBuffer() }
    val send by rememberUpdatedState(onCodePoint)
    val allow by rememberUpdatedState(allowCommit)
    LaunchedEffect(buffer) { if (enabled) buffer.forward({ allow(it) }) { send(it) } }
    BasicTextField(
        // Dialog dismissal must not move IME focus into the remote session.
        enabled = enabled,
        state = buffer.field,
        inputTransformation = buffer.handleBackspace(onBackspace),
        modifier = modifier
            .size(1.dp)
            .alpha(0f)
            .focusRequester(focusRequester)
            .onFocusChanged { onFocusChange(it.isFocused) },
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = Color.Transparent),
        keyboardOptions = KeyboardOptions(
            keyboardType = if (remoteIME) KeyboardType.Ascii else KeyboardType.Text,
            imeAction = ImeAction.None,
            autoCorrectEnabled = false,
            showKeyboardOnFocus = true,
        ),
        cursorBrush = SolidColor(Color.Transparent),
        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 1),
    )
}

@Composable
private fun SessionKeyboardBar(
    localIME: Boolean,
    onToggleIME: (() -> Unit)?,
    onSwitchInput: (() -> Unit)?,
    held: HeldModifiers,
    onKey: (Int, String) -> Unit,
    onHideKeyboard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val esc = stringResource(R.string.session_key_esc)
    val tab = stringResource(R.string.session_key_tab)
    val enter = stringResource(R.string.session_key_enter)
    val backspace = stringResource(R.string.session_key_backspace)
    val arrowLeft = stringResource(R.string.session_key_arrow_left)
    val arrowUp = stringResource(R.string.session_key_arrow_up)
    val arrowDown = stringResource(R.string.session_key_arrow_down)
    val arrowRight = stringResource(R.string.session_key_arrow_right)

    Surface(
        modifier = modifier
            .widthIn(max = 640.dp)
            .fillMaxWidth()
            .touchBarrier(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                onToggleIME?.let { toggle ->
                    FilterChip(selected = localIME, onClick = toggle,
                        label = { Text(stringResource(R.string.hp_local_ime)) })
                }
                onSwitchInput?.let { switch ->
                    AssistChip(onClick = switch, label = { Text(stringResource(R.string.hp_switch_input)) })
                }
                MODIFIER_KEYS.forEach { key ->
                    ModifierButton(key, held)
                }
                KeyboardBarDivider()
                AssistChip(onClick = { onKey(KEY_ESCAPE, esc) }, label = { Text(esc) })
                AssistChip(onClick = { onKey(KEY_TAB, tab) }, label = { Text(tab) })
                ToolbarButton(
                    icon = Icons.AutoMirrored.Outlined.KeyboardReturn,
                    label = enter,
                    onClick = { onKey(KEY_RETURN, enter) },
                )
                ToolbarButton(
                    icon = Icons.AutoMirrored.Outlined.Backspace,
                    label = backspace,
                    onClick = { onKey(KEY_BACKSPACE, backspace) },
                )
                KeyboardBarDivider()
                ToolbarButton(
                    icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    label = arrowLeft,
                    onClick = { onKey(KEY_LEFT, arrowLeft) },
                )
                ToolbarButton(
                    icon = Icons.Filled.KeyboardArrowUp,
                    label = arrowUp,
                    onClick = { onKey(KEY_UP, arrowUp) },
                )
                ToolbarButton(
                    icon = Icons.Filled.KeyboardArrowDown,
                    label = arrowDown,
                    onClick = { onKey(KEY_DOWN, arrowDown) },
                )
                ToolbarButton(
                    icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    label = arrowRight,
                    onClick = { onKey(KEY_RIGHT, arrowRight) },
                )
            }
            KeyboardBarDivider()
            ToolbarButton(
                icon = Icons.Outlined.KeyboardHide,
                label = stringResource(R.string.session_keyboard_hide),
                onClick = onHideKeyboard,
            )
        }
    }
}

@Composable
private fun KeyboardBarDivider() {
    VerticalDivider(Modifier.height(26.dp))
}

@Composable
private fun ChromeRestoreButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilledTonalIconButton(onClick = onClick, modifier = modifier) {
        Icon(
            imageVector = Icons.Filled.KeyboardArrowUp,
            contentDescription = stringResource(R.string.session_show_controls),
        )
    }
}

@Composable
private fun DownloadDialog(
    onDismiss: () -> Unit,
    onDownload: (String) -> Unit,
) {
    var path by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.session_download)) },
        text = {
            OutlinedTextField(
                value = path,
                onValueChange = { path = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.session_download_hint)) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onDownload(path.trim()) },
                enabled = path.isNotBlank(),
            ) {
                Text(stringResource(R.string.session_download_start))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.editor_cancel))
            }
        },
    )
}

@Composable
private fun ClipboardComposeDialog(
    initial: String,
    spice: Boolean,
    onDismiss: () -> Unit,
    onSend: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(
            securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn,
        ),
        title = { Text(stringResource(R.string.session_clipboard_action)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.session_clipboard_hint)) },
                supportingText = if (spice) {
                    { Text(stringResource(R.string.spice_send_text_hint)) }
                } else null,
                minLines = 3,
                maxLines = 5,
            )
        },
        confirmButton = {
            TextButton(onClick = { onSend(text) }, enabled = text.isNotEmpty()) {
                Text(stringResource(R.string.session_clipboard_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.editor_cancel)) }
        },
    )
}

private const val IME_OPEN_GRACE_MS = 1200L
private const val VIEWPORT_SETTLE_MS = 120L

// Wheel scrolling: one RFB button press/release pair per step of finger travel.

// X11 keysyms for the keys the accessory bar can send.
internal const val KEY_SHIFT = 0xFFE1
internal const val KEY_CONTROL = 0xFFE3
internal const val KEY_ALT = 0xFFE9
internal const val KEY_SUPER = 0xFFEB
internal const val KEY_ESCAPE = 0xFF1B
internal const val KEY_TAB = 0xFF09
internal const val KEY_RETURN = 0xFF0D
private const val KEY_BACKSPACE = 0xFF08
internal const val KEY_LEFT = 0xFF51
internal const val KEY_UP = 0xFF52
internal const val KEY_RIGHT = 0xFF53
internal const val KEY_DOWN = 0xFF54

private const val MODIFIER_CONTROL = 1
private const val MODIFIER_ALT = 1 shl 1
private const val MODIFIER_SHIFT = 1 shl 2
private const val MODIFIER_META = 1 shl 3

private data class PendingDownload(val handle: Int, val root: File)

private suspend fun discardDownload(download: PendingDownload?) {
    if (download != null) {
        withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) { download.root.deleteRecursively() }
    }
}

private data class PendingUpload(val handle: Int, val uris: List<Uri>)

// A finger down owns its key until lifted. Only completed taps are one-shot.
internal class HeldModifiers(private val send: (Int, Boolean) -> Unit) {
    var active by mutableIntStateOf(0)
        private set
    var locked by mutableIntStateOf(0)
        private set
    private var fingers = 0
    private var usedWhilePressed = 0
    private val lastTap = mutableMapOf<Int, Long>()

    fun start(flag: Int, now: Long, doubleTimeout: Long) {
        val previous = lastTap.remove(flag)
        if (active and flag != 0) {
            if (previous != null && now - previous in 0..doubleTimeout) locked = locked or flag
            else release(flag)
            return
        }
        fingers = fingers or flag
        active = active or flag
        send(MODIFIER_KEYS.first { it.flag == flag }.keysym, true)
    }

    fun finish(flag: Int, now: Long, tap: Boolean) {
        if (fingers and flag == 0) return
        fingers = fingers and flag.inv()
        if (!tap || usedWhilePressed and flag != 0) release(flag) else lastTap[flag] = now
    }

    fun consume() {
        usedWhilePressed = usedWhilePressed or fingers
        release(active and (locked or fingers).inv())
    }
    fun clear() = release(active)

    private fun release(mask: Int) {
        if (mask == 0) return
        for (key in MODIFIER_KEYS.asReversed()) if (mask and key.flag != 0) {
            lastTap.remove(key.flag)
            send(key.keysym, false)
        }
        active = active and mask.inv()
        usedWhilePressed = usedWhilePressed and mask.inv()
        fingers = fingers and mask.inv()
        locked = locked and mask.inv()
    }
}

@Composable
private fun ModifierButton(key: ModifierKey, held: HeldModifiers) {
    val active = held.active and key.flag != 0
    val locked = held.locked and key.flag != 0
    val config = androidx.compose.ui.platform.LocalViewConfiguration.current
    val label = stringResource(key.labelRes)
    val lockLabel = stringResource(R.string.modifier_locked)
    val colors = MaterialTheme.colorScheme
    androidx.compose.material3.Surface(
        shape = MaterialTheme.shapes.small,
        color = when { locked -> colors.primary; active -> colors.secondaryContainer; else -> colors.surface },
        border = androidx.compose.foundation.BorderStroke(1.dp, if (active) colors.primary else colors.outline),
        modifier = Modifier.semantics {
            selected = active
            if (locked) stateDescription = lockLabel
            onClick {
                val now = android.os.SystemClock.uptimeMillis()
                held.start(key.flag, now, config.doubleTapTimeoutMillis)
                held.finish(key.flag, now, true)
                true
            }
        }.pointerInput(key, held) {
            detectTapGestures(onPress = {
                val start = android.os.SystemClock.uptimeMillis()
                held.start(key.flag, start, viewConfiguration.doubleTapTimeoutMillis)
                var released = false
                try { released = tryAwaitRelease() } finally {
                    val end = android.os.SystemClock.uptimeMillis()
                    held.finish(key.flag, end, released && end - start < viewConfiguration.longPressTimeoutMillis)
                }
            })
        },
    ) {
        Text(if (locked) "● $label" else label, Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelLarge)
    }
}

private data class ModifierKey(val flag: Int, val keysym: Int, val labelRes: Int)

private val MODIFIER_KEYS = listOf(
    ModifierKey(MODIFIER_CONTROL, KEY_CONTROL, R.string.session_key_ctrl),
    ModifierKey(MODIFIER_ALT, KEY_ALT, R.string.session_key_alt),
    ModifierKey(MODIFIER_SHIFT, KEY_SHIFT, R.string.session_key_shift),
    ModifierKey(MODIFIER_META, KEY_SUPER, R.string.session_key_meta),
)

/**
 * Keeps a bar in the pointer hit path so taps on its padding cannot fall through to the
 * canvas underneath, without consuming anything from its child buttons or scroller.
 */
private fun Modifier.touchBarrier(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent()
        }
    }
}

/** Saves the current remote frame to the photo library, reporting through the snackbar. */
internal fun captureScreenshot(
    context: Context,
    scope: CoroutineScope,
    snackbarHostState: SnackbarHostState,
    capture: suspend () -> Bitmap?,
) {
    scope.launch {
        val snapshot = capture()
        if (snapshot == null) {
            snackbarHostState.showSnackbar(context.getString(R.string.session_screenshot_empty))
            return@launch
        }
        val saved = withContext(Dispatchers.IO) {
            runCatching { writeScreenshot(context, snapshot) }.isSuccess
        }
        snackbarHostState.showSnackbar(
            context.getString(
                if (saved) {
                    R.string.session_screenshot_saved
                } else {
                    R.string.session_screenshot_failed
                },
            ),
        )
    }
}

private fun writeScreenshot(context: Context, bitmap: Bitmap): Uri {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        error("Saving screenshots requires Android 10")
    }
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "Scrctl-${System.currentTimeMillis()}.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Scrctl")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = resolver.insert(
        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
        values,
    ) ?: error("Unable to create a photo entry")
    try {
        resolver.openOutputStream(uri)?.use { output ->
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                error("Unable to encode the screenshot")
            }
        } ?: error("Unable to open the photo entry")
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
    } catch (error: Throwable) {
        resolver.delete(uri, null, null)
        throw error
    }
    return uri
}

@Composable
internal fun SessionSystemBars(isFullscreen: Boolean) {
    val view = LocalView.current
    DisposableEffect(isFullscreen) {
        val controller = view.context.findActivity()?.window?.let {
            WindowCompat.getInsetsController(it, view)
        }
        controller?.apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (isFullscreen) {
                hide(WindowInsetsCompat.Type.systemBars())
            } else {
                show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    // The canvas stays dark in both app themes, so system bar icons stay light.
    SystemBarIconAppearance(darkIcons = false)
}
