package org.scrctl.android.gui.update

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.scrctl.android.gui.BuildConfig
import org.scrctl.android.gui.data.UpdateChannel

internal sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Current : UpdateState
    data object Empty : UpdateState
    data class CheckFailed(val error: Throwable) : UpdateState
    data class Available(
        val info: UpdateInfo,
        val progress: DownloadProgress? = null,
        val apk: File? = null,
        val installing: Boolean = false,
        val needsPermission: Boolean = false,
        val error: Throwable? = null,
    ) : UpdateState
}

// Activity scope keeps a transfer alive when the sheet or settings screen closes.
internal class UpdateViewModel(application: Application) : AndroidViewModel(application) {
    private val updater = ApkUpdater(application)
    private val store = UpdateStateStore(application)
    private val mutableState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state = mutableState.asStateFlow()
    private var job: Job? = null
    private var channel: UpdateChannel? = null

    fun open(selection: UpdateChannel) {
        val pending = mutableState.value as? UpdateState.Available
        if (channel == selection && (pending?.apk != null || pending?.error != null)) return
        check(selection)
    }

    fun check(selection: UpdateChannel) {
        val current = mutableState.value as? UpdateState.Available
        if (current?.progress != null || current?.installing == true) return
        if (channel == selection && mutableState.value == UpdateState.Checking) return
        channel = selection
        job?.cancel()
        mutableState.value = UpdateState.Checking
        job = viewModelScope.launch {
            try {
                val result = UpdateChecker.check(
                    BuildConfig.RELEASE_VERSION, selection, store.installedSnapshot(), BuildConfig.VERSION_CODE,
                ).getOrThrow()
                mutableState.value = when (result) {
                    UpdateCheck.NoReleases -> UpdateState.Empty
                    UpdateCheck.UpToDate -> UpdateState.Current
                    is UpdateCheck.Available -> UpdateState.Available(result.info, apk = updater.cached(result.info))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                mutableState.value = UpdateState.CheckFailed(e)
            }
        }
    }

    fun refreshPermission() {
        val current = mutableState.value as? UpdateState.Available ?: return
        if (current.needsPermission && updater.canInstall()) {
            mutableState.value = current.copy(needsPermission = false)
        }
    }

    fun cancelDownload() {
        val current = mutableState.value as? UpdateState.Available ?: return
        if (current.progress == null) return
        job?.cancel()
        mutableState.value = UpdateState.Available(current.info)
    }

    fun downloadOrInstall() {
        val current = mutableState.value as? UpdateState.Available ?: return
        if (current.progress != null || current.installing || current.info.downloadUrl == null) return
        val ready = UpdateState.Available(current.info)
        val apk = current.apk
        job = viewModelScope.launch {
            try {
                if (apk == null) {
                    mutableState.value = ready.copy(progress = DownloadProgress())
                    val file = updater.download(current.info) { progress ->
                        withContext(Dispatchers.Main.immediate) {
                            mutableState.value = ready.copy(progress = progress)
                        }
                    }
                    mutableState.value = ready.copy(apk = file)
                } else if (!updater.canInstall()) {
                    updater.requestInstallPermission()
                    mutableState.value = ready.copy(apk = apk, needsPermission = true)
                } else {
                    mutableState.value = ready.copy(apk = apk, installing = true)
                    updater.install(apk)
                    if (current.info.tag.equals("snapshot", ignoreCase = true)) {
                        store.markInstallStarted(current.info.label)
                    }
                    mutableState.value = ready.copy(apk = apk)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                val reusable = apk?.takeUnless { e is InvalidUpdateApk || e is OlderUpdateApk }
                mutableState.value = ready.copy(apk = reusable, error = e)
            }
        }
    }
}
