package org.scrctl.android.gui.session

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.sameEndpoint

/** An imported viewer ticket cannot be used to open a second connection. */
internal enum class BackgroundPolicy {
    PauseUpdates, ReleaseTransport, KeepTransport;

    fun shouldPause(visible: Boolean, transferring: Boolean) = !visible && when (this) {
        PauseUpdates -> true
        ReleaseTransport -> !transferring
        KeepTransport -> false
    }
}

/** Serialized by the transport owner. A cancelled FFI wait does not prove the command was
 * never applied, so always send the matching resume after an uncertain pause. */
internal class VncFramePause(private val timeoutMs: Long = 5_000) {
    private var paused = false

    fun attached() { paused = false }

    suspend fun sync(
        pause: Boolean,
        beforeRefresh: suspend () -> Unit,
        send: suspend (Boolean) -> Unit,
    ): Boolean {
        if (pause == paused) return true
        if (!pause) beforeRefresh()
        paused = pause
        return try {
            withTimeoutOrNull(timeoutMs) {
                send(pause)
                true
            } == true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * Main-thread lifecycle for the surface decoders. Stop synchronously before Android destroys
 * the TextureView. A quick return must wait for the old native owner to finish its cleanup.
 */
internal class VideoBackground(
    private val scope: CoroutineScope,
    private val stop: () -> Job?,
    private val resume: suspend () -> Unit,
) {
    private val foreground = MutableStateFlow(true)
    private var stopped: Job? = null
    private var restart: Job? = null
    private var closed = false

    var transferring = false
        private set

    suspend fun awaitForeground() = foreground.first { it }

    fun update(visible: Boolean, busy: Boolean) {
        if (closed) return
        foreground.value = visible
        transferring = busy
        if (BackgroundPolicy.ReleaseTransport.shouldPause(visible, busy)) {
            if (stopped == null) stopped = stop()
            return
        }
        val previous = stopped ?: return
        if (!visible || restart?.isActive == true) return
        restart = scope.launch {
            previous.join()
            if (!closed && foreground.value && stopped === previous) {
                stopped = null
                resume()
            }
        }
    }

    fun close() {
        closed = true
        restart?.cancel()
        stopped = null
    }
}

/** A background resume belongs to the already-authorized endpoint and route only. */
internal class ResumeTarget(
    private val target: Connection,
    initial: Connection?,
    private val tunnelRevision: String?,
) {
    @Volatile private var saved = initial

    fun loginSaved() { saved = target }

    fun matches(current: Connection?, revision: String?): Boolean {
        val previous = saved
        if (target.tunnelId != null && (revision == null || revision != tunnelRevision)) return false
        if (previous == null) return current == null && !target.isHp && !target.isProxmox
        if (current == null || current.id != target.id || !target.sameEndpoint(current) ||
            current.tunnelId != target.tunnelId || current.spiceCaPem != target.spiceCaPem ||
            current.ssh != target.ssh || current.wireGuardConfig != target.wireGuardConfig ||
            current.openVpnConfig != target.openVpnConfig
        ) return false
        return current.username == previous.username && current.hpPassword == previous.hpPassword &&
            current.vncPassword == previous.vncPassword && current.proxmoxPassword == previous.proxmoxPassword
    }
}
