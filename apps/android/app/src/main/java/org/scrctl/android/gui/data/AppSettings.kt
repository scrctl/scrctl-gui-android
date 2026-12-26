package org.scrctl.android.gui.data

enum class ThemeMode { System, Light, Dark }

enum class FrameRenderer { Software, Hardware }

enum class QualityPreset {
    Low, Balanced, High;

    companion object {
        val Default = High

        fun fromStored(value: String): QualityPreset = entries.firstOrNull { it.name == value } ?: Default
    }
}

enum class UpdateChannel { Release, PreRelease, Snapshot }

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.System,
    val updateChannel: UpdateChannel = UpdateChannel.Release,
    val librarySort: LibrarySortOrder = LibrarySortOrder.Az,
    /** Browse for computers advertising VNC over Bonjour on the local network. */
    val discoverNearby: Boolean = true,
    val showSessionPreviews: Boolean = true,
    val showRemoteCursor: Boolean = true,
    val frameRenderer: FrameRenderer = FrameRenderer.Software,
    val toolbarItems: List<SessionToolbarItem> = SessionToolbarItem.entries,
)
