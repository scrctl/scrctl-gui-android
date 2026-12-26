package org.scrctl.android.gui.ui.session

// Recreate the gesture handler even if loss and recovery arrive in one Compose frame.
// The next handler starts at awaitFirstDown, never in the middle of the old drag.
internal data class SessionInputState(val suspended: Boolean = false, val generation: Long = 0) {
    fun invalidate() = copy(generation = generation + 1)

    fun suspendInput(value: Boolean) = when {
        value == suspended -> this
        value -> SessionInputState(true, generation + 1)
        else -> copy(suspended = false)
    }
}
