package org.scrctl.android.gui.ios

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.repeatOnLifecycle
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.NearbyDevice
import org.scrctl.android.gui.data.SessionToolbarItem
import org.scrctl.android.gui.ui.session.MirrorSessionToolbar
import org.scrctl.android.gui.ui.session.SessionSystemBars
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.scrctl.android.MirrorView
import java.util.concurrent.atomic.AtomicReference

@Composable
internal fun rememberIphoneIntegration(
    discover: Boolean,
    toolbarItems: List<SessionToolbarItem>,
): IphoneIntegration? {
    if (!org.scrctl.android.gui.data.Engine.Xdb.available) return null
    val context = LocalContext.current.applicationContext
    val controller = remember(context) { IphoneController(context) }
    val state by controller.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var active by remember { mutableStateOf(false) }
    var discoveryJob by remember { mutableStateOf<Job?>(null) }
    fun start(action: suspend () -> Unit) {
        if (!active || !discover || discoveryJob?.isCompleted == false) return
        discoveryJob = scope.launch { action() }
    }

    LifecycleResumeEffect(controller) {
        active = true
        onPauseOrDispose {
            active = false
            discoveryJob?.cancel()
            controller.cancel()
        }
    }
    LaunchedEffect(discover, active) {
        if (discover && active) {
            discoveryJob?.join()
            start(controller::discover)
        }
    }

    return IphoneIntegration(
        discovery = IphoneDiscoveryState(state.devices, state.busy, state.canCancel, state.message, state.pin),
        refresh = { start(controller::discover) },
        pair = { start(controller::pair) },
        prepare = { device -> start { controller.prepare(device) } },
        cancel = controller::cancel,
        session = { device, onExit -> IphoneSession(controller, device, toolbarItems, onExit) },
    )
}

@Composable
private fun IphoneSession(
    controller: IphoneController,
    device: NearbyDevice.Iphone,
    toolbarItems: List<SessionToolbarItem>,
    onExit: () -> Unit,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { androidx.compose.material3.SnackbarHostState() }
    val mirror = remember { AtomicReference<MirrorView?>() }
    var observing by rememberSaveable(device.id) { mutableStateOf(false) }
    var showTraffic by remember(device.id) { mutableStateOf(false) }
    var fullscreen by rememberSaveable { mutableStateOf(true) }
    var controls by rememberSaveable { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }
    SessionSystemBars(fullscreen)
    val owner = LocalLifecycleOwner.current
    val lifecycleState by owner.lifecycle.currentStateAsState()
    val visible = lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    // A dialog can pause input while the mirror is still visible. Stop the
    // native stream only when hidden, then reopen the same device on return.
    LifecycleResumeEffect(device) {
        onPauseOrDispose { mirror.get()?.releaseTouch() }
    }
    LaunchedEffect(owner, device, attempt) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            controller.mirror(device) { frame ->
                val view = mirror.get()
                if (view == null) frame.bitmap.recycle() else view.submit(frame)
                view != null
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        if (visible && state.mirroring) {
            AndroidView(
                factory = { context ->
                    MirrorView(context).apply {
                        acceptsFrame = { true }
                        keepScreenOn = true
                        onTouch = { slot, point, down, move ->
                            controller.queueTouch(slot, point, down, move)
                        }
                        mirror.set(this)
                    }
                },
                update = { view ->
                    if (observing) view.releaseTouch()
                    view.isEnabled = !observing
                },
                onRelease = { view ->
                    mirror.compareAndSet(view, null)
                    view.clear()
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        val error = state.message
        if (error != null && !state.mirroring && !state.busy) {
            Column(Modifier.safeDrawingPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(error, color = Color.White, modifier = Modifier.padding(bottom = 16.dp))
                Button(onClick = { attempt++ }) { Text(stringResource(R.string.session_reconnect)) }
            }
        } else if (!state.hasFrame) {
            CircularProgressIndicator()
        }
        if (showTraffic && visible && state.mirroring) {
            org.scrctl.android.gui.ui.session.TrafficPanel(controller, true,
                Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(8.dp), controller::trafficBytes)
        }
        androidx.compose.material3.SnackbarHost(snackbar, Modifier.align(Alignment.TopCenter).safeDrawingPadding())
        val dock = Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(12.dp)
        if (controls) {
            MirrorSessionToolbar(
                showTraffic = showTraffic, onTraffic = { showTraffic = !showTraffic },
                items = toolbarItems,
                observing = observing,
                onToggleObserve = {
                    if (!observing) mirror.get()?.releaseTouch()
                    observing = !observing
                },
                fullscreen = fullscreen,
                onToggleFullscreen = { fullscreen = !fullscreen },
                onScreenshot = {
                    org.scrctl.android.gui.ui.session.captureScreenshot(context, scope, snackbar) {
                        mirror.get()?.screenshot()
                    }
                },
                onHide = { controls = false },
                onDisconnect = onExit,
                modifier = dock,
            )
        } else {
            FilledTonalIconButton(onClick = { controls = true }, modifier = dock) {
                Icon(Icons.Filled.KeyboardArrowUp, stringResource(R.string.session_show_controls))
            }
        }
    }
}
