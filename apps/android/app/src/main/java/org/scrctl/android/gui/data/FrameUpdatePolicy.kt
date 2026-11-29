package org.scrctl.android.gui.data

enum class FrameUpdateMode { Live, OnDemand }

enum class FrameUpdatePolicy {
    Auto, Live, OnDemand;

    // Without a reliable transport/backlog signal, Auto starts and stays in
    // the lower-latency mode. The mode itself is never stored in the profile.
    val initialMode: FrameUpdateMode
        get() = if (this == Live) FrameUpdateMode.Live else FrameUpdateMode.OnDemand

    companion object {
        fun fromStored(value: String): FrameUpdatePolicy =
            entries.firstOrNull { it.name == value } ?: Auto
    }
}
