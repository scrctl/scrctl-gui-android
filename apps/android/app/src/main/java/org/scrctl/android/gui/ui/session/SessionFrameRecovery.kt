package org.scrctl.android.gui.ui.session

internal const val SESSION_RECOVERY_DEADLINE_MS = 30_000L
private const val QUIET_MS = 8_000L
private const val ACTIVE_FRAME_INTERVAL_MS = 3_000L

internal enum class FrameRecoveryAction { Probe, Expired }

/** A static desktop is normal. Verify it on path changes, new input after a
 * quiet period, or once after a burst of naturally arriving remote frames. */
internal class SessionFrameRecovery {
    private var lastFrameAt: Long? = null
    private var lastInputAt: Long? = null
    private var activeStream = false
    private var probeAt: Long? = null

    val probing: Boolean get() = probeAt != null

    fun reset() {
        lastFrameAt = null
        lastInputAt = null
        suspendWatching()
    }

    fun suspendWatching() {
        activeStream = false
        probeAt = null
    }

    /** Core requests a complete VNC frame on resume, so don't send a second request here. */
    fun refreshStarted(now: Long) {
        if (lastFrameAt == null) return // initial connection has its own first-frame deadline
        activeStream = false
        probeAt = now
    }

    fun recordFrame(now: Long, canArm: Boolean = true) {
        activeStream = canArm && !probing && lastFrameAt?.let { now - it <= ACTIVE_FRAME_INTERVAL_MS } == true
        lastFrameAt = now
        probeAt = null
    }

    fun check(
        now: Long,
        inputAt: Long? = null,
        pathCheck: Boolean = false,
        transferProgressAt: Long? = null,
    ): FrameRecoveryAction? {
        val lastFrame = lastFrameAt ?: return null
        val newInput = inputAt != null && inputAt != lastInputAt
        lastInputAt = inputAt
        probeAt?.let { started ->
            val lastProgress = maxOf(started, transferProgressAt ?: started)
            return FrameRecoveryAction.Expired.takeIf { now - lastProgress >= SESSION_RECOVERY_DEADLINE_MS }
        }
        val quietSinceFrame = now - lastFrame >= QUIET_MS
        val inputAfterQuiet = newInput && inputAt - lastFrame >= QUIET_MS
        if (pathCheck || inputAfterQuiet || (quietSinceFrame && activeStream)) {
            activeStream = false
            probeAt = now
            return FrameRecoveryAction.Probe
        }
        return null
    }
}
