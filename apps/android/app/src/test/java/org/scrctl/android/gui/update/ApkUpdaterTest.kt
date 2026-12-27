package org.scrctl.android.gui.update

import java.io.ByteArrayOutputStream
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkUpdaterTest {
    private val content = ByteArray(128 * 1024) { it.toByte() }

    @Test
    fun reportsBytesAndPercentage() = runBlocking {
        val output = ByteArrayOutputStream()
        val reports = mutableListOf<DownloadProgress>()
        copyApk(content.inputStream(), output, content.size.toLong()) { reports.add(it) }
        assertArrayEquals(content, output.toByteArray())
        assertEquals(50, reports.first().percent)
        assertEquals(100, reports.last().percent)
        assertEquals(content.size.toLong(), reports.last().bytes)
    }

    @Test
    fun unknownLengthReportsOnlyBytes() = runBlocking {
        var last = DownloadProgress()
        copyApk(content.inputStream(), ByteArrayOutputStream(), -1) { last = it }
        assertEquals(content.size.toLong(), last.bytes)
        assertNull(last.percent)
    }

    @Test
    fun rejectsEmptyAndIncompleteDownloads() = runBlocking {
        for (bytes in listOf(byteArrayOf(), content)) {
            val error = runCatching {
                copyApk(bytes.inputStream(), ByteArrayOutputStream(), if (bytes.isEmpty()) -1 else bytes.size + 1L) {}
            }.exceptionOrNull()
            assertTrue(error is InvalidUpdateApk)
        }
    }

    @Test
    fun cancellationStopsBeforeNextChunk() = runBlocking {
        val output = ByteArrayOutputStream()
        val job = launch {
            copyApk(content.inputStream(), output, -1) { cancel() }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(output.size() in 1 until content.size)
    }
}
