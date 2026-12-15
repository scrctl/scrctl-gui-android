package org.scrctl.android.gui.session

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InputStream
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private const val CHUNK_SIZE = 64 * 1024
private const val EPOCH_1904_OFFSET = 2_082_844_800L
private const val FILE_MODE = 0x81A4 // 0100644

private data class PickedFile(val uri: Uri, val name: String, val size: Long, val temp: File? = null)

/**
 * Uploads the picked documents through the Apple file transfer messages. The
 * caller must have announced the drag-in first; [destination] comes from the
 * server's upload request.
 */
suspend fun uploadPickedFiles(
    session: RemoteSession,
    handle: Int,
    destination: String,
    uris: List<Uri>,
    resolver: ContentResolver,
    cacheDir: File,
    onProgress: (String) -> Unit,
): List<String> = withContext(Dispatchers.IO) {
    val files = mutableListOf<PickedFile>()
    try {
        for (uri in uris) {
            files += describe(resolver, uri, cacheDir)
        }
        if (files.isEmpty()) throw IOException("Unable to read the selected files")
        session.uploadDestination(handle, destination)
        session.uploadSummary(handle, files.sumOf { it.size }, files.size, 0)
        val stamp = ((System.currentTimeMillis() / 1000) + EPOCH_1904_OFFSET) and 0xFFFFFFFFL
        for (file in files) {
            withContext(Dispatchers.Main.immediate) { onProgress(file.name) }
            session.uploadEntry(
                handle,
                TransferEntry(
                    kind = TransferEntryKind.File,
                    name = file.name,
                    dataSize = file.size,
                    resourceSize = 0,
                    mode = FILE_MODE,
                    nesting = 0,
                    created = stamp,
                    accessed = stamp,
                    changed = stamp,
                    modified = stamp,
                    finderInfo = ByteArray(32),
                    linkTarget = null,
                ),
            )
            val input = file.temp?.inputStream() ?: resolver.openInputStream(file.uri)
                ?: throw IOException("cannot open ${file.name}")
            input.use { stream ->
                val buffer = ByteArray(CHUNK_SIZE)
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    session.uploadData(handle, if (read == buffer.size) buffer.copyOf() else buffer.copyOf(read))
                }
            }
        }
        session.uploadComplete(handle)
        files.map { it.name }
    } finally {
        files.forEach { file -> file.temp?.delete() }
    }
}

private suspend fun describe(resolver: ContentResolver, uri: Uri, cacheDir: File): PickedFile {
    var name = "file"
    var size = -1L
    resolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
        null,
        null,
        null,
    )?.use { cursor ->
        if (cursor.moveToFirst()) {
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                name = cursor.getString(nameIndex)
            }
            if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                size = cursor.getLong(sizeIndex)
            }
        }
    }
    if (size >= 0) return PickedFile(uri, name, size)

    // Some providers do not report a size; cache the stream so the summary and
    // the entry description carry the exact byte count.
    val temp = File.createTempFile("scrctl-upload-", null, cacheDir)
    try {
        val input = resolver.openInputStream(uri) ?: throw IOException("cannot open $name")
        input.use { source ->
            temp.outputStream().use { output ->
                val buffer = ByteArray(CHUNK_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = source.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                }
            }
        }
    } catch (error: Exception) {
        temp.delete()
        throw error
    }
    return PickedFile(Uri.fromFile(temp), name, temp.length(), temp)
}

/** One transfer on one transport. A rejected or abandoned transfer cannot resume on another guest. */
interface SpiceUploadTarget {
    val id: UInt
    suspend fun start(name: String, size: ULong)
    suspend fun write(chunk: ByteArray)
    suspend fun finish()
    suspend fun cancel()
}

internal suspend fun uploadSpiceDocument(
    target: SpiceUploadTarget,
    uri: Uri,
    resolver: ContentResolver,
    cacheDir: File,
): String = withContext(Dispatchers.IO) {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    val file = describe(resolver, uri, cacheDir)
    try {
        currentCoroutineContext().ensureActive()
        val stream = file.temp?.inputStream() ?: resolver.openInputStream(file.uri) ?: throw IOException()
        stream.use { uploadSpiceStream(target, file.name, file.size, it) }
        file.name
    } finally {
        file.temp?.delete()
    }
}

internal suspend fun uploadSpiceStream(
    target: SpiceUploadTarget,
    name: String,
    size: Long,
    stream: InputStream,
) {
    require(target.id != 0u && size >= 0L)
    require(name.isNotBlank() && name != "." && name != ".." && name.toByteArray().size <= 255)
    require(name.none { it.isISOControl() || it == '/' || it == '\\' || it == ':' })
    currentCoroutineContext().ensureActive()
    var finished = false
    try {
        target.start(name, size.toULong())
        val buffer = ByteArray(CHUNK_SIZE)
        var remaining = size
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = stream.read(buffer)
            if (count < 0) break
            if (count == 0 || count > remaining) throw IOException()
            currentCoroutineContext().ensureActive()
            target.write(buffer.copyOf(count))
            remaining -= count.toLong()
        }
        if (remaining != 0L) throw IOException()
        currentCoroutineContext().ensureActive()
        target.finish() // The guest's final acknowledgement is the only success signal.
        finished = true
    } finally {
        if (!finished) withContext(NonCancellable) {
            runCatching { withTimeoutOrNull(2_000) { target.cancel() } }
        }
    }
}
