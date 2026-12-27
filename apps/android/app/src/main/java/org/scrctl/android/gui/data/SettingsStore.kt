package org.scrctl.android.gui.data

import androidx.core.content.edit
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

enum class ToolbarDock { Top, Bottom, Left, Right }

/** Application preferences stored outside the encrypted connection library. */
class SettingsStore(context: Context) {
    private val preferences =
        context.applicationContext.getSharedPreferences("openscreens.settings", Context.MODE_PRIVATE)

    fun toolbarDock() = enumValueOrDefault(preferences.getString("toolbarDock", null), ToolbarDock.Bottom)
    fun observeToolbarDock() = observePreference("toolbarDock", ::toolbarDock)
    fun setToolbarDock(edge: ToolbarDock) = preferences.edit { putString("toolbarDock", edge.name) }

    fun restorePosition() = preferences.getFloat("restoreX", 1f) to preferences.getFloat("restoreY", 1f)
    fun setRestorePosition(x: Float, y: Float) =
        preferences.edit {
            putFloat("restoreX", x)
            putFloat("restoreY", y)
        }

    private fun toolbarItems() = SessionToolbarItem.decode(preferences.getString("toolbarItems", null))

    fun showRemoteCursor(): Boolean = preferences.getBoolean("showRemoteCursor", true)

    fun observeToolbarItems() = observePreference("toolbarItems", ::toolbarItems)

    fun observeShowRemoteCursor() = observePreference("showRemoteCursor", ::showRemoteCursor)

    private fun <T> observePreference(preference: String, read: () -> T) = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == preference || key == null) trySend(read())
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        trySend(read())
        awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    fun load(): AppSettings = AppSettings(
        themeMode = enumValueOrDefault(preferences.getString("themeMode", null), ThemeMode.System),
        updateChannel = enumValueOrDefault(
            preferences.getString("updateChannel", null),
            UpdateChannel.Release,
        ),
        librarySort = enumValueOrDefault(
            preferences.getString("librarySort", null),
            LibrarySortOrder.Az,
        ),
        discoverNearby = preferences.getBoolean("discoverNearby", true),
        showSessionPreviews = preferences.getBoolean("showSessionPreviews", true),
        showRemoteCursor = showRemoteCursor(),
        frameRenderer = enumValueOrDefault(preferences.getString("frameRenderer", null), FrameRenderer.Software),
        toolbarItems = toolbarItems(),
    )

    fun save(settings: AppSettings) {
        preferences.edit {
            putString("themeMode", settings.themeMode.name)
            putString("updateChannel", settings.updateChannel.name)
            putString("librarySort", settings.librarySort.name)
            putBoolean("discoverNearby", settings.discoverNearby)
            putBoolean("showSessionPreviews", settings.showSessionPreviews)
            putBoolean("showRemoteCursor", settings.showRemoteCursor)
            putString("frameRenderer", settings.frameRenderer.name)
            putString("toolbarItems", settings.toolbarItems.joinToString(",") { it.id })
        }
    }

    private inline fun <reified T : Enum<T>> enumValueOrDefault(value: String?, default: T): T =
        runCatching { enumValueOf<T>(value ?: default.name) }.getOrDefault(default)
}
