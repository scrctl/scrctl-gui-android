package org.scrctl.android.gui.ui.session

import androidx.compose.foundation.text.input.insert
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteKeyboardBufferTest {
    @Test fun spiceChecksAnEntireCommitBeforeTypingAnyPart() = runBlocking {
        val buffer = RemoteKeyboardBuffer()
        val sent = mutableListOf<Int>()
        val rejected = mutableListOf<String>()
        val forward = launch(start = CoroutineStart.UNDISPATCHED) {
            buffer.forward({ text ->
                supportsSpiceKeys(text).also { if (!it) rejected.add(text) }
            }) { sent.add(it) }
        }
        try {
            buffer.field.edit { insert(length, "start中文😀end\r\n") }
            Snapshot.sendApplyNotifications()
            yield()
            assertEquals(listOf("start中文😀end\n"), rejected)
            assertEquals(emptyList<Int>(), sent)
            buffer.field.edit { insert(length, "Az2!\t\n") }
            Snapshot.sendApplyNotifications()
            yield()
            assertEquals("Az2!\t\n".map(Char::code), sent)
        } finally {
            forward.cancelAndJoin()
        }
    }

    @Test fun cumulativeEditsAndRepeatedCommitsAreEachConsumedOnce() = runBlocking {
        val buffer = RemoteKeyboardBuffer()
        val sent = mutableListOf<Int>()
        val forward = launch(start = CoroutineStart.UNDISPATCHED) { buffer.forward { sent.add(it) } }
        try {
            buffer.field.edit { insert(length, "Q") }
            buffer.field.edit { insert(length, "7") }
            Snapshot.sendApplyNotifications()
            yield()
            assertEquals("Q7".map(Char::code), sent)

            repeat(2) {
                buffer.field.edit { insert(length, "Q") }
                Snapshot.sendApplyNotifications()
                yield()
            }
            assertEquals("Q7QQ".map(Char::code), sent)

            buffer.field.edit { insert(length, "😀😀") }
            Snapshot.sendApplyNotifications()
            yield()
            assertEquals("Q7QQ".map(Char::code) + listOf(0x1F600, 0x1F600), sent)

            sent.clear()
            buffer.field.edit { insert(length, "+&\r\n\n") }
            Snapshot.sendApplyNotifications()
            yield()
            assertEquals(listOf(0x2B, 0x26, KEY_RETURN, KEY_RETURN), sent.map(::x11Keysym))
        } finally {
            forward.cancelAndJoin()
        }
    }
}
