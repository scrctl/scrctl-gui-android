package org.scrctl.android.gui.session

/** Uses monotonic time and decoder acknowledgements only. Never inspects screen content. */
internal class HpVideoRecovery {
    private var unanswered = 0
    private var firstInput = 0L
    private var skipped: Long? = null
    private var overtakenAt = 0L
    private var laterOutputs = 0
    private var nextSkipRecovery = 0L

    fun resetDecoder() {
        unanswered = 0
        skipped = null
        laterOutputs = 0
    }

    fun submitted(now: Long) {
        if (unanswered++ == 0) firstInput = now
    }

    fun stalled(now: Long) = unanswered >= 3 && now - firstInput >= 1000

    // A single pending buffer at disconnect is normal. Only count subsequent
    // outputs that actually passed the same unresolved reference picture.
    fun output(now: Long, pts: Long, oldestReference: Long?): Boolean {
        unanswered = 0
        if (oldestReference == null || oldestReference >= pts) {
            skipped = null
            return false
        }
        if (skipped != oldestReference) {
            skipped = oldestReference
            overtakenAt = now
            laterOutputs = 0
        }
        if (++laterOutputs < 16 || now - overtakenAt < 750 || now < nextSkipRecovery) return false
        nextSkipRecovery = now + 30000
        return true
    }

    private var waitingSince: Long? = null
    private var due = 0L
    private var attempts = 0
    private var traffic = false

    // Core already requested a key frame for the explicit refresh.
    fun refreshSent(now: Long) {
        waitingSince = now
        traffic = false
        attempts = 1
        due = now + 500
    }

    fun feedback(now: Long, incomplete: Boolean, lost: Boolean, video: Boolean, send: () -> Boolean) {
        if (!incomplete) {
            waitingSince = null
            attempts = 0
            traffic = false
            return
        }
        val since = waitingSince ?: now.also { waitingSince = it }
        traffic = traffic || video
        if (now < due) return
        if (attempts == 0 && !lost && now - since < 1000) return
        if (attempts > 0 && (!traffic || attempts >= 5)) return
        if (!send()) {
            due = now + 75
            return
        }
        traffic = false
        due = now + (500L shl attempts.coerceAtMost(3))
        attempts++
    }
}
