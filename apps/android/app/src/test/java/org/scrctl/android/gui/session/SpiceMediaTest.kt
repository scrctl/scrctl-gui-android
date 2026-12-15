package org.scrctl.android.gui.session

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpiceMediaTest {
    private class Target(override val id: UInt = 42u) : SpiceUploadTarget {
        var started = false
        val sizes = mutableListOf<Int>()
        val bytes = ByteArrayOutputStream()
        var reject = false
        var waitForAck = false
        val finishing = CompletableDeferred<Unit>()
        var cancelled = false

        override suspend fun start(name: String, size: ULong) {
            started = true
        }

        override suspend fun write(chunk: ByteArray) {
            sizes.add(chunk.size)
            bytes.write(chunk)
        }

        override suspend fun finish() {
            finishing.complete(Unit)
            if (reject) throw IOException()
            if (waitForAck) awaitCancellation()
        }

        override suspend fun cancel() {
            cancelled = true
        }
    }

    @Test fun streamsBoundedChunksAndEmptyFilesWithoutExtraWrites() = runBlocking {
        val bytes = ByteArray(131_075) { it.toByte() }
        val target = Target()
        uploadSpiceStream(target, "测试.bin", bytes.size.toLong(), ByteArrayInputStream(bytes))
        assertEquals(listOf(65_536, 65_536, 3), target.sizes)
        assertArrayEquals(bytes, target.bytes.toByteArray())
        assertTrue(target.finishing.isCompleted)
        assertFalse(target.cancelled)
        val empty = Target()
        uploadSpiceStream(empty, "empty", 0, ByteArrayInputStream(ByteArray(0)))
        assertTrue(empty.started && empty.finishing.isCompleted)
        assertTrue(empty.sizes.isEmpty())
    }

    @Test fun rejectsInvalidIdAndPathsBeforeAnnouncing() = runBlocking {
        for (name in listOf("", ".", "..", "a/b", "a\\b", "c:file", "x\n", "a\u0000b", "文".repeat(86))) {
            val target = Target()
            val failure = runCatching { uploadSpiceStream(target, name, 0, ByteArray(0).inputStream()) }
            assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
            assertFalse(target.started)
        }
        val zero = Target(0u)
        assertTrue(runCatching { uploadSpiceStream(zero, "ok", 0, ByteArray(0).inputStream()) }.isFailure)
        assertFalse(zero.started)
    }

    @Test fun changedSizeAndNegativeAcknowledgementAreNotSuccess() = runBlocking {
        for (expected in listOf(1L, 3L)) {
            val target = Target()
            val result = runCatching { uploadSpiceStream(target, "file", expected, ByteArray(2).inputStream()) }
            assertTrue(result.isFailure && target.cancelled)
            assertFalse(target.finishing.isCompleted)
        }
        val denied = Target().apply { reject = true }
        val result = runCatching { uploadSpiceStream(denied, "file", 2, ByteArray(2).inputStream()) }
        assertTrue(result.isFailure && denied.cancelled && denied.finishing.isCompleted)
    }

    @Test fun canCancelWhileWaitingForGuestConfirmation() = runBlocking {
        val target = Target().apply { waitForAck = true }
        val job = launch { uploadSpiceStream(target, "file", 1, ByteArray(1).inputStream()) }
        target.finishing.await()
        assertTrue(job.isActive)
        job.cancelAndJoin()
        assertTrue(target.cancelled)
    }

    @Test fun onlyAcceptsCompleteMonoOrStereoS16Frames() {
        val mono = SpicePcmFormat(44_100, 1)
        val stereo = SpicePcmFormat(48_000, 2)
        assertTrue(mono.accepts(2))
        assertFalse(mono.accepts(3))
        assertTrue(stereo.accepts(4))
        assertFalse(stereo.accepts(2))
        assertFalse(stereo.accepts(0))
        assertTrue(runCatching { SpicePcmFormat(0, 2) }.isFailure)
        assertTrue(runCatching { SpicePcmFormat(48_000, 3) }.isFailure)
    }

    @Test fun mapsBothSpiceAxesAndPreservesVncMasks() {
        assertEquals(listOf(8, 16, 32, 64), WheelStep.entries.map { it.mask })
        assertEquals(listOf(0, 0, -1, 1), WheelStep.entries.map { it.stepsX })
        assertEquals(listOf(-1, 1, 0, 0), WheelStep.entries.map { it.stepsY })
    }
}
