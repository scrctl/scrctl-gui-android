package org.scrctl.android.gui.ui.session

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.*
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.*
import org.scrctl.android.gui.session.openRoute
import org.scrctl.android.gui.session.renderHp
import uniffi.rfb_ffi.HpSession

private class HpControls {
    var active: HpSession? = null
    var enabled by mutableStateOf(false)
    var ready by mutableStateOf(false)
    fun send(record: ByteArray) {
        val current = active ?: return
        if (!current.submit(record)) current.disconnect()
    }
    fun release() {
        if (enabled) send(byteArrayOf(3, 0, 0, 0, 0, 0, 0, 0))
        enabled = false
    }
    fun pointer(x: Int, y: Int, button: Int) {
        if (enabled && ready) send(byteArrayOf(1, button.toByte(), (x shr 8).toByte(), x.toByte(),
            (y shr 8).toByte(), y.toByte(), 0, 0))
    }
    fun key(code: Int, down: Boolean) {
        if (enabled && ready) send(byteArrayOf(2, if (down) 1 else 0, 0, code.toByte(), 0, 0, 0, 0))
    }
}

private val ansiKeys = "abcdefghijklmnopqrstuvwxyz0123456789 -=[]\\;',./`\n".toList().zip(
    listOf(0,11,8,2,14,3,5,4,34,38,40,37,46,45,31,35,12,15,1,17,32,9,13,7,16,6,
        29,18,19,20,21,23,22,26,28,25,49,27,24,33,30,42,41,39,43,47,44,50,36)
).toMap()

@SuppressLint("ClickableViewAccessibility")
@Composable
internal fun HpViewerScreen(connection: Connection, observeOnly: Boolean,
    onRemember: (Connection) -> Boolean, onConnected: () -> Unit, onExit: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { ConnectionStore.shared(context) }
    val tunnels by store.tunnels.collectAsState()
    val target = remember(connection.id) { connection }
    val tunnel = tunnels.singleOrNull { it.id == target.tunnelId && it.revision == target.hpTunnelRevision &&
        target.protocol.accepts(it.kind) }
    val stale = target.hasInlineTunnel || !target.sameEndpoint(connection) || connection.hasInlineTunnel ||
        (target.tunnelId != null && tunnel == null) || !privateMacAddress(target.host) ||
        target.port != 5900 || target.hpSize !in listOf("720p", "1080p")
    val videoWidth = if (target.hpSize == "720p") 1280 else 1920
    val videoHeight = if (videoWidth == 1280) 720 else 1080
    val controls = remember(target) { HpControls() }
    var running by remember(target) { mutableStateOf(validHpField(target.hpPassword)) }
    var password by remember(target) { mutableStateOf(target.hpPassword) }
    var save by remember(target) { mutableStateOf(target.hpPassword.isNotEmpty()) }
    var failed by remember(target) { mutableStateOf(false) }
    var output by remember(target) { mutableStateOf<Surface?>(null) }
    var typing by remember(target) { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, controls) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                controls.release()
                typing = false
            }
            if (event == Lifecycle.Event.ON_STOP) {
                controls.active?.disconnect()
                running = false
                password = ""
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            controls.release()
            controls.active?.disconnect()
        }
    }
    BackHandler { onExit() }

    if (!running || stale) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.hp_name), style = MaterialTheme.typography.titleLarge)
            Text(target.username + " @ " + target.host)
            Text(stringResource(if (stale) R.string.hp_stale else R.string.hp_trust))
            if (!stale) {
                if (failed) Text(stringResource(R.string.hp_failed), color = MaterialTheme.colorScheme.error)
                OutlinedTextField(value = password, onValueChange = { password = it }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), label = { Text(stringResource(R.string.hp_password)) })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = save, onCheckedChange = { save = it })
                    Text(stringResource(R.string.hp_remember))
                }
                Button(enabled = validHpField(password) && validHpField(target.username), onClick = {
                    if (!save && connection.hpPassword.isNotEmpty() && !onRemember(connection.copy(hpPassword = ""))) {
                        Toast.makeText(context, R.string.session_remember_failed, Toast.LENGTH_LONG).show()
                    } else {
                        running = true
                        failed = false
                    }
                }) { Text(stringResource(R.string.hp_connect)) }
            }
            TextButton(onClick = onExit) { Text(stringResource(android.R.string.cancel)) }
        }
        return
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onExit) { Text(stringResource(R.string.session_disconnect)) }
            if (!observeOnly) {
                FilterChip(enabled = controls.ready, selected = controls.enabled,
                    onClick = { if (controls.enabled) controls.release() else controls.enabled = true },
                    label = { Text(stringResource(R.string.hp_control)) })
                if (controls.enabled) {
                    TextButton(onClick = { typing = true }) { Text("Aa") }
                    TextButton(onClick = { controls.key(51, true); controls.key(51, false) }) { Text("⌫") }
                }
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            AndroidView(modifier = Modifier.aspectRatio(16f / 9f), factory = { ctx ->
                SurfaceView(ctx).apply {
                    keepScreenOn = target.keepScreenAwake
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) { output = holder.surface }
                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            if (output === holder.surface) {
                                output = null
                                controls.release()
                                controls.active?.disconnect()
                                running = false
                            }
                        }
                    })
                    setOnTouchListener { view, e ->
                        if (!controls.enabled || !controls.ready) return@setOnTouchListener false
                        val x = (e.x * videoWidth / view.width).toInt().coerceIn(0, videoWidth - 1)
                        val y = (e.y * videoHeight / view.height).toInt().coerceIn(0, videoHeight - 1)
                        when (e.actionMasked) {
                            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> controls.pointer(x, y, 1)
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> controls.pointer(x, y, 0)
                        }
                        true
                    }
                }
            })
            if (!controls.ready) Text(stringResource(R.string.hp_waiting))
        }
    }
    if (typing && controls.enabled) {
        var text by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { typing = false },
            title = { Text(stringResource(R.string.hp_input)) },
            text = {
                OutlinedTextField(text, { if (it.length <= 24) text = it },
                    isError = text.any { it.lowercaseChar() !in ansiKeys })
            },
            confirmButton = {
                TextButton(enabled = text.isNotEmpty() && text.all { it.lowercaseChar() in ansiKeys }, onClick = {
                    text.forEach {
                        val code = ansiKeys.getValue(it.lowercaseChar())
                        if (it.isUpperCase()) controls.key(56, true)
                        controls.key(code, true)
                        controls.key(code, false)
                        if (it.isUpperCase()) controls.key(56, false)
                    }
                    typing = false
                }) { Text(stringResource(R.string.hp_send)) }
            })
    }

    val surface = output ?: return
    LaunchedEffect(surface, target) {
        var first = true
        val secret = password
        password = ""
        try {
            val route = tunnel?.openRoute(context)
            try {
                ensureActive()
                check((route == null) == (target.tunnelId == null))
                check(tunnel == null || store.tunnels.value.contains(tunnel))
                val session = HpSession.openVia(target.host, target.hpSize, target.username, secret, route)
                controls.active = session
                try {
                    withContext(Dispatchers.IO) {
                        session.renderHp(surface, videoWidth, videoHeight) { shown ->
                            withContext(Dispatchers.Main.immediate) {
                                if (!shown) controls.release()
                                controls.ready = shown
                                if (shown && first) {
                                    first = false
                                    controls.enabled = !observeOnly && !target.startInObserveMode &&
                                        owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                                    onConnected()
                                    if (save && secret != connection.hpPassword &&
                                        !onRemember(target.copy(hpPassword = secret))) {
                                        Toast.makeText(context, R.string.session_remember_failed, Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    controls.release()
                    controls.ready = false
                    controls.active = null
                    session.disconnect()
                    session.destroy()
                }
            } finally {
                route?.destroy()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Never expose the credential, route profile, or native diagnostics in the UI.
        }
        running = false
        failed = true
    }
}
