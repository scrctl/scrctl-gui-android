package org.scrctl.android.gui.session

import org.junit.Assert.*
import org.junit.Test

class HpRtpTest {
    private val lane = HpRtp(7u, 101u)
    private fun packet(seq: Int, ts: Int, vararg payload: Int, last: Boolean = true): ByteArray =
        byteArrayOf(0x80.toByte(), (if (last) 229 else 101).toByte(), (seq shr 8).toByte(), seq.toByte(),
            0, 0, 0, ts.toByte(), 0, 0, 0, 7) + payload.map { it.toByte() }.toByteArray()
    private fun parameters(seq: Int) = packet(seq, 1, 96, 1, 0, 3, 64, 1, 9, 0, 3, 66, 1, 8,
        0, 3, 68, 1, 7)

    @Test fun reassemblesFragmentAcrossSequenceWrap() {
        assertNull(lane.accept(parameters(65534)))
        assertNull(lane.accept(packet(65535, 2, 98, 1, 0x93, 5, last = false)))
        val pic = lane.accept(packet(0, 2, 98, 1, 0x53, 6))!!
        assertTrue(pic.sync)
        assertEquals(21, pic.config.size)
        assertArrayEquals(byteArrayOf(0,0,0,1,38,1,5,6), pic.bytes)
        assertFalse(lane.waiting)
        assertNull(lane.accept(packet(0, 2, 98, 1, 0x53, 6)))
    }

    @Test fun malformedDataOrLossRequiresNewKeyframe() {
        lane.accept(parameters(1))
        assertNotNull(lane.accept(packet(2, 2, 38, 1, 3)))
        assertNull(lane.accept(packet(4, 3, 2, 1, 7)))
        assertTrue(lane.waiting)
        assertNotNull(lane.accept(packet(5, 4, 38, 1, 8)))
        assertNull(lane.accept(packet(6, 5, 96, 1, 0, 50, 2, 1)))
        assertTrue(lane.waiting)
        assertNull(lane.accept(packet(7, 6, 98, 1, 0x93, 3)))
        assertNull(lane.accept(packet(8, 7, 38, 1, 7).also { it[0] = 0x90.toByte() }))
        assertNull(lane.accept(packet(9, 8, 38, 1, 7).also { it[11] = 2 }))
        assertTrue(lane.waiting)
    }

    @Test fun lostMarkerDoesNotEmitDamagedPicture() {
        lane.accept(parameters(1))
        assertNotNull(lane.accept(packet(2, 2, 38, 1, 9)))
        lane.accept(packet(3, 3, 2, 1, 4, last = false))
        lane.expire()
        assertTrue(lane.waiting)
        assertNull(lane.accept(packet(4, 3, 2, 1, 5)))
        assertNull(lane.accept(packet(5, 4, 2, 1, 5)))
    }
}
