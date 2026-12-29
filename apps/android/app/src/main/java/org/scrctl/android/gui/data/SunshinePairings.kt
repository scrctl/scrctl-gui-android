package org.scrctl.android.gui.data

import androidx.core.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.Base64

/** Access is serialized by ConnectionStore. Neither the library nor saved UI state contains client keys. */
internal class SunshinePairings(
    private val noBackupDir: File,
    private val encrypt: (ByteArray, ByteArray) -> ByteArray,
    private val decrypt: (ByteArray, ByteArray) -> ByteArray,
) {
    class Snapshot(val envelope: ByteArray?, val identity: ByteArray?) {
        val unreadable get() = envelope != null && identity == null
    }

    private fun binding(endpoint: String) = "sunshine/v1/$endpoint".toByteArray()

    private fun file(endpoint: String): AtomicFile {
        val digest = MessageDigest.getInstance("SHA-256").digest(binding(endpoint))
        val name = Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        return AtomicFile(File(noBackupDir, "sunshine/$name.enc"))
    }

    private fun envelope(endpoint: String): ByteArray? = try {
        file(endpoint).readFully()
    } catch (_: FileNotFoundException) {
        null
    }

    fun read(endpoint: String): Snapshot {
        val payload = envelope(endpoint) ?: return Snapshot(null, null)
        val identity = runCatching { decrypt(payload, binding(endpoint)) }.getOrNull()
        return Snapshot(payload, identity?.takeIf { it.isNotEmpty() })
    }

    fun save(endpoint: String, previous: Snapshot, identity: ByteArray): Boolean {
        // A second window may have completed pairing while this one was waiting for a PIN.
        if (identity.isEmpty() || !envelope(endpoint).contentEquals(previous.envelope)) return false
        val payload = encrypt(identity, binding(endpoint))
        val output = file(endpoint)
        val stream = output.startWrite()
        try {
            stream.write(payload)
            output.finishWrite(stream)
        } catch (error: Exception) {
            output.failWrite(stream)
            throw error
        }
        return envelope(endpoint).contentEquals(payload)
    }

    fun delete(endpoint: String) = file(endpoint).delete()
}
