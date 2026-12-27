package org.scrctl.android.gui.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A non-success response while downloading an update APK; localized by the UI. */
class UpdateDownloadHttpException(val statusCode: Int) :
    java.io.IOException("Download failed with HTTP $statusCode")

class InvalidUpdateApk : java.io.IOException()

class OlderUpdateApk(val candidate: Long, val installed: Long) : java.io.IOException()

/** Downloads a release APK and hands it to the system package installer. */
class ApkUpdater(private val context: Context) {
    private val directory get() = File(context.cacheDir, "updates")

    // Rolling snapshots reuse the URL, but GitHub assigns each uploaded APK a new ID.
    private fun target(id: Long) = File(directory, "ScrctlGui-$id.apk")

    suspend fun cached(info: UpdateInfo): File? = withContext(Dispatchers.IO) {
        val file = target(info.assetId ?: return@withContext null)
        if (!file.isFile) return@withContext null
        try {
            validate(file)
            file
        } catch (_: java.io.IOException) {
            file.delete()
            null
        }
    }

    suspend fun download(info: UpdateInfo, progress: suspend (DownloadProgress) -> Unit): File =
        withContext(Dispatchers.IO) {
            val url = URL(requireNotNull(info.downloadUrl))
            require(url.protocol == "https")
            val connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", "ScrctlGui-Android")
            }
            directory.mkdirs()
            val partial = File.createTempFile("incoming-", ".apk", directory)
            try {
                val code = connection.responseCode
                if (code != HttpURLConnection.HTTP_OK) throw UpdateDownloadHttpException(code)
                connection.inputStream.use { input ->
                    partial.outputStream().use { output ->
                        copyApk(input, output, connection.contentLengthLong, progress)
                    }
                }
                currentCoroutineContext().ensureActive()
                validate(partial)
                currentCoroutineContext().ensureActive()
                val file = target(info.assetId ?: 0L)
                if (!partial.renameTo(file)) throw java.io.IOException("Cannot store APK")
                directory.listFiles()?.filter { it != file && it.name.startsWith("ScrctlGui-") && it.extension == "apk" }?.forEach { it.delete() }
                file
            } finally {
                partial.delete()
                connection.disconnect()
            }
        }

    fun canInstall() = context.packageManager.canRequestPackageInstalls()

    fun requestInstallPermission() {
        context.startActivity(
            Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                "package:${context.packageName}".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private fun validate(file: File) {
        val packageManager = context.packageManager
        val candidate = packageManager.getPackageArchiveInfo(file.path, 0)
            ?.takeIf { it.packageName == context.packageName }
            ?: throw InvalidUpdateApk()
        val installed = packageManager.getPackageInfo(context.packageName, 0)
        val candidateVersion = PackageInfoCompat.getLongVersionCode(candidate)
        val installedVersion = PackageInfoCompat.getLongVersionCode(installed)
        if (candidateVersion < installedVersion) {
            throw OlderUpdateApk(candidateVersion, installedVersion)
        }
    }

    suspend fun install(file: File) {
        withContext(Dispatchers.IO) { validate(file) }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.updates",
            file,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

data class DownloadProgress(val bytes: Long = 0, val total: Long? = null) {
    val percent: Int? get() = total?.takeIf { it > 0 }?.let {
        (bytes.toDouble() * 100 / it).toInt().coerceIn(0, 100)
    }
}

internal suspend fun copyApk(
    input: InputStream,
    output: OutputStream,
    length: Long,
    progress: suspend (DownloadProgress) -> Unit,
) {
    val total = length.takeIf { it > 0 }
    val buffer = ByteArray(64 * 1024)
    var bytes = 0L
    var lastReport = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = input.read(buffer)
        if (count < 0) break
        output.write(buffer, 0, count)
        bytes += count
        val now = System.nanoTime()
        if (bytes == count.toLong() || now - lastReport >= 150_000_000L) {
            progress(DownloadProgress(bytes, total))
            lastReport = now
        }
    }
    if (bytes == 0L || (total != null && bytes != total)) throw InvalidUpdateApk()
    progress(DownloadProgress(bytes, total))
}
