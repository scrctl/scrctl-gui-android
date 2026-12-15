package org.scrctl.android.gui.ui.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Tracks only the connection milestones exposed to the UI, using monotonic milliseconds. */
internal class SessionConnectionProgress(guest: Boolean, now: Long) {
    enum class Stage { Connecting, RequestingPermission, FirstFrame }

    data class Wait(val stage: Stage, private val started: Long) {
        fun seconds(now: Long): Long = (now - started).coerceAtLeast(0L) / 1_000
    }

    data class LastWait(val stage: Stage, val seconds: Long)

    var waiting by mutableStateOf<Wait?>(null)
        private set
    var lastWait by mutableStateOf<LastWait?>(null)
        private set

    init {
        start(guest, now)
    }

    fun start(guest: Boolean, now: Long) {
        lastWait = null
        waiting = Wait(if (guest) Stage.RequestingPermission else Stage.Connecting, now)
    }

    fun connected(now: Long) {
        waiting = Wait(Stage.FirstFrame, now)
    }

    fun receivedRemoteFrame() {
        waiting = null
    }

    fun failed(now: Long) {
        lastWait = waiting?.let { LastWait(it.stage, it.seconds(now)) }
        waiting = null
    }
}
