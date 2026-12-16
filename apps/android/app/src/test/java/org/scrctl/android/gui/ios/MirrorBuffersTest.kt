package org.scrctl.android.gui.ios

import org.junit.Assert.*
import org.junit.Test
import org.scrctl.android.Point
import org.scrctl.android.TouchContacts

class MirrorBuffersTest {
    @Test fun bgraRowsIgnorePaddingAndReuseScratch() {
        val buffer = MirrorPixels()
        val expected = intArrayOf(0xff010203.toInt(), 0x80040506.toInt())
        val initial = buffer.unpack(byteArrayOf(3, 2, 1, -1, 6, 5, 4, -128), 2, 1, 8)
        assertArrayEquals(expected, initial)
        for (stride in listOf(4, 5, 8)) {
            val bytes = ByteArray(stride * 2) { 42 }
            byteArrayOf(3, 2, 1, -1).copyInto(bytes)
            byteArrayOf(6, 5, 4, -128).copyInto(bytes, stride)
            val result = buffer.unpack(bytes, 1, 2, stride)
            assertSame(initial, result)
            assertArrayEquals(expected, result)
        }
        assertThrows(IllegalArgumentException::class.java) { buffer.unpack(ByteArray(7), 1, 2, 4) }
        assertThrows(IllegalArgumentException::class.java) { buffer.unpack(ByteArray(4), Int.MAX_VALUE, 1, 4) }
    }

    @Test fun interleavedMovesPreserveSlotsAndReleaseBeforeReuse() {
        val queue = MirrorTouches()
        val contacts = TouchContacts { id, point, down, move -> queue.add(MirrorTouch(id, point, down, move)) }
        val a = Point(.1f, .1f)
        val b = Point(.3f, .4f)
        contacts.down(99, a)
        contacts.down(37, b)
        contacts.move(99, b)
        contacts.move(37, a)
        contacts.move(99, a)
        contacts.up(37, b)
        contacts.down(77, a)
        contacts.release()
        assertEquals(listOf(
            MirrorTouch(0, a, true, false), MirrorTouch(1, b, true, false),
            MirrorTouch(1, a, true, true), MirrorTouch(0, a, true, true),
            MirrorTouch(1, b, false, false), MirrorTouch(1, a, true, false),
            MirrorTouch(0, a, false, false), MirrorTouch(1, a, false, false),
        ), queue.take())
        assertTrue(queue.take().isEmpty())
    }

    @Test fun onlyFiveContactsRemainActive() {
        val queue = MirrorTouches()
        val contacts = TouchContacts { id, point, down, move -> queue.add(MirrorTouch(id, point, down, move)) }
        repeat(7) { contacts.down(it + 10, Point(.5f, .5f)) }
        assertEquals((0..4).toList(), queue.take().map { it.slot })
        contacts.release()
        assertEquals((0..4).toList(), queue.take().filter { !it.down }.map { it.slot })
    }
}
