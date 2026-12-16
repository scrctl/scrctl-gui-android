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

    @Test fun parametersAreOnlyInCodecConfig() {
        val combined = packet(1, 1, 96, 1, 0, 3, 64, 1, 9, 0, 3, 66, 1, 8,
            0, 3, 68, 1, 7, 0, 3, 38, 1, 128)
        val frame = lane.accept(combined)!!
        assertEquals(21, frame.config.size)
        assertArrayEquals(byteArrayOf(0,0,0,1,38,1,128.toByte()), frame.bytes)
    }

    @Test fun sharedKeyboardMapsChordsAndPunctuation() {
        val keys = HpKeys()
        val events = mutableListOf<Pair<Byte, Byte>>()
        fun key(symbol: Int, down: Boolean) = keys.send(symbol, down) { events.add(it[3] to it[1]) }
        key(0xffeb, true)
        key('A'.code, true)
        key('A'.code, false)
        key(0xffeb, false)
        key('!'.code, true)
        key('!'.code, false)
        assertEquals(listOf(55,56,0,0,56,55,56,18,18,56), events.map { it.first.toInt() })
        assertEquals(listOf(1,1,1,0,0,0,1,1,0,0), events.map { it.second.toInt() })
    }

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

    private fun tiled(strip: Int, seq: Int, ts: Int, vararg payload: Int, last: Boolean = true) =
        packet(seq, ts, *payload, last = last).also { it[11] = (7 + strip).toByte() }
    private fun init4(lane: HpRtp) {
        lane.accept(tiled(0, 10, 1, 96, 1, 255, 255, 0, 3, 64, 1, 9, 0, 3, 66, 1, 8,
            0, 3, 68, 1, 7, 0, 3, 38, 1, 6))!!
    }

    @Test fun stripsUseOneChainAndPerSourceSequenceNumbers() {
        val four = HpRtp(7u, 101u, true)
        init4(four)
        val p = four.accept(tiled(1, 77, 1, 2, 1, 0, 0, 9))!!
        assertEquals(1, p.strip)
        assertEquals(1, p.desktop)
        assertArrayEquals(byteArrayOf(0,0,0,1,2,1,9), p.bytes)
        assertNull(four.accept(tiled(3, 987, 1, 98, 1, 129, 0, 1, 6, last = false)))
        val q = four.accept(tiled(3, 988, 1, 98, 1, 65, 0, 1, 7))!!
        assertArrayEquals(byteArrayOf(0,0,0,1,2,1,6,7), q.bytes)
        assertFalse(four.waiting)
        assertNotNull(four.accept(tiled(1, 78, 2, 2, 1, 0, 2, 8)))
        assertNull(four.accept(tiled(2, 56, 2, 2, 1, 0, 4, 7)))
        assertTrue(four.waiting)
        assertNotNull(four.accept(tiled(0, 15, 3, 38, 1, 0, 5, 8)))
        assertFalse(four.waiting)
    }

    @Test fun lossAtMarkerCanPreserveRecoveryIdr() {
        val four = HpRtp(7u, 101u, true)
        init4(four)
        val epoch = four.generation
        assertNull(four.accept(tiled(1, 2, 2, 98, 1, 147, 0, 4, 9, last = false)))
        val recovered = four.accept(tiled(1, 3, 2, 98, 1, 83, 0, 4, 7))!!
        assertTrue(recovered.sync)
        assertTrue(four.generation > epoch)
        assertNull(four.accept(tiled(2, 7, 2, 2, 1, 0)))
        assertTrue(four.waiting)
    }

    @Test fun desktopIsCompleteBeforePresentationAndNeverMixesAfterLoss() {
        val d = HpDesktop()
        assertFalse(d.begin(1))
        for (lane in 0..2) assertFalse(d.updated(lane))
        assertFalse(d.pending)
        assertTrue(d.updated(3))
        d.presented()
        assertFalse(d.begin(2))
        assertFalse(d.updated(1))
        assertTrue(d.begin(3))
        d.presented()
        d.clear()
        assertFalse(d.updated(3))
        assertFalse(d.pending)
        val rows = (0..3).flatMap { lane ->
            val bottom = HpDesktop.bottom(lane)
            (maxOf(0,bottom) until bottom + HpDesktop.ROWS).toList()
        }
        assertEquals((0 until 2160).toList(), rows.sorted())
        assertEquals(-16, HpDesktop.bottom(3))
        assertEquals(3839, hpPixel(1440f,1440,3840))
        assertEquals(2159, hpPixel(809.99f,810,2160))
        assertEquals(544, hpPixel(204f,810,2160))
        assertEquals(0, hpPixel(-2f,1440,3840))
    }
}
