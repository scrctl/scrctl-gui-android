package org.scrctl.android.gui.session

import org.junit.Assert.*
import org.junit.Test

class HpRtpTest {
    @Test fun hpSpecialKeysKeepBothEdges() {
        val keys = HpKeys()
        val cases = mapOf(
            0xff08 to 51, 0xff0d to 36, 0xff09 to 48, 0xff1b to 53,
            0xff50 to 115, 0xff57 to 119, 0xff55 to 116, 0xff56 to 121,
            0xff63 to 114, 0xffff to 117, 0xffbe to 122, 0xffc9 to 111,
            0xff8d to 76, 0xffb0 to 82, 0xffb9 to 92, 0xffe4 to 62, 0xffec to 54,
        )
        for ((symbol, code) in cases) {
            val records = mutableListOf<ByteArray>()
            keys.send(symbol, true) { records.add(it) }
            keys.send(symbol, false) { records.add(it) }
            assertEquals(listOf(1, 0), records.map { it[1].toInt() })
            assertEquals(listOf(code, code), records.map { it[3].toInt() })
        }
    }

    @Test fun burstLossCountsMissingPacketsOnceAcrossWrap() {
        lane.accept(parameters(65534))
        lane.accept(parameters(2))
        lane.accept(parameters(1))
        lane.accept(parameters(2))
        assertEquals(3L, lane.missingPackets)
    }

    @Test fun localTextUsesOneBoundedUtf8Record() {
        val text = "A中🍎"
        assertArrayEquals(byteArrayOf(6,0,0,0,0,0,0,8) + text.toByteArray(), hpPasteRecord(text))
        assertEquals(4096, hpPasteRecord("a".repeat(4088))!!.size)
        assertNull(hpPasteRecord("中".repeat(1363)))
        assertNull(hpPasteRecord("a\u0000b"))
        assertNull(hpPasteRecord(""))
    }

    private val lane = HpRtp(7u, 101u)
    private fun packet(seq: Int, ts: Int, vararg payload: Int, last: Boolean = true): ByteArray =
        byteArrayOf(0x80.toByte(), (if (last) 229 else 101).toByte(), (seq shr 8).toByte(), seq.toByte(),
            0, 0, 0, ts.toByte(), 0, 0, 0, 7) + payload.map { it.toByte() }.toByteArray()
    private fun parameters(seq: Int) = packet(seq, 1, 96, 1, 0, 3, 64, 1, 9, 0, 3, 66, 1, 8,
        0, 3, 68, 1, 7)

    @Test fun identifiesStripFormatsAndSurvivesTruncatedSps() {
        // libx265 IDRs, one black 3840 x 544 strip per format.
        fun sps(hex: String) = byteArrayOf(0,0,0,1) + hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val main = sps("420101016000000300900000030000030078a001e0200885965654a4c2f016808000000300800000030084")
        assertEquals(HpHevcFormat(3840,544,1,8), HpHevcFormat.parse(main))
        assertEquals(HpHevcFormat(3840,544,3,8), HpHevcFormat.parse(sps("4201010408000003009e0800000300007890003c040110b2caca94985e02d0100000030010000003001080")))
        assertEquals(HpHevcFormat(3840,544,1,10), HpHevcFormat.parse(sps("420101022000000300900000030000030078a001e0200884d965654a4c2f0168080000030008000003000840")))
        for (length in 0..25) assertNull(HpHevcFormat.parse(main.copyOf(length)))
        assertNull(HpHevcFormat.parse(ByteArray(100) { if (it == 4) 66 else 0 }))
    }

    @Test fun missingFirstSliceAndBadHeadersCannotStartDecode() {
        lane.accept(parameters(1))
        assertNull(lane.accept(packet(2, 2, 38, 1, 4)))
        assertNull(lane.accept(packet(3, 3, 38, 0, 128)))
        assertNull(lane.accept(packet(4, 4, 166, 1, 128)))
        assertTrue(lane.waiting)
        assertNull(lane.accept(packet(5, 5, 38, 1, 128, last = false)))
        assertNotNull(lane.accept(packet(6, 5, 38, 1, 4)))
        assertFalse(lane.waiting)
    }

    @Test fun manualRefreshDropsPartialPictureAndWaitsForIntactSync() {
        lane.accept(parameters(1))
        val first = lane.accept(packet(2, 2, 38, 1, 128))!!
        lane.accept(packet(3, 3, 98, 1, 0x93, 128, last = false))
        val generation = lane.generation
        lane.lost()
        assertEquals(generation + 1, lane.generation)
        assertNull(lane.accept(packet(4, 3, 98, 1, 0x53, 1)))
        assertNull(lane.accept(packet(5, 4, 2, 1, 128)))
        assertTrue(lane.waiting)
        val fresh = lane.accept(packet(6, 5, 38, 1, 128))!!
        assertArrayEquals(first.config, fresh.config)
        assertFalse(lane.waiting)
    }

    @Test fun parametersAreOnlyInCodecConfig() {
        val combined = packet(1, 1, 96, 1, 0, 3, 64, 1, 9, 0, 3, 66, 1, 8,
            0, 3, 68, 1, 7, 0, 3, 38, 1, 128)
        val frame = lane.accept(combined)!!
        assertEquals(21, frame.config.size)
        assertArrayEquals(byteArrayOf(0,0,0,1,38,1,128.toByte()), frame.bytes)
    }

    @Test fun remoteInputSourceUsesBalancedControlSpace() {
        val keys = HpKeys()
        val events = mutableListOf<Pair<Int, Int>>()
        sendChord(' '.code, listOf(0xffe3)) { symbol, down ->
            keys.send(symbol, down) { events.add(it[3].toInt() to it[1].toInt()) }
        }
        assertEquals(listOf(59 to 1, 49 to 1, 49 to 0, 59 to 0), events)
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
        assertNull(lane.accept(packet(65535, 2, 98, 1, 0x93, 133, last = false)))
        val pic = lane.accept(packet(0, 2, 98, 1, 0x53, 6))!!
        assertTrue(pic.sync)
        assertEquals(21, pic.config.size)
        assertArrayEquals(byteArrayOf(0,0,0,1,38,1,133.toByte(),6), pic.bytes)
        assertFalse(lane.waiting)
        assertNull(lane.accept(packet(0, 2, 98, 1, 0x53, 6)))
    }

    @Test fun malformedDataOrLossRequiresNewKeyframe() {
        lane.accept(parameters(1))
        assertNotNull(lane.accept(packet(2, 2, 38, 1, 131)))
        assertNull(lane.accept(packet(4, 3, 2, 1, 7)))
        assertTrue(lane.waiting)
        assertNotNull(lane.accept(packet(5, 4, 38, 1, 136)))
        assertNull(lane.accept(packet(6, 5, 96, 1, 0, 50, 2, 1)))
        assertTrue(lane.waiting)
        assertNull(lane.accept(packet(7, 6, 98, 1, 0x93, 3)))
        assertNull(lane.accept(packet(8, 7, 38, 1, 7).also { it[0] = 0x90.toByte() }))
        assertNull(lane.accept(packet(9, 8, 38, 1, 7).also { it[11] = 2 }))
        assertTrue(lane.waiting)
    }

    @Test fun lostMarkerDoesNotEmitDamagedPicture() {
        lane.accept(parameters(1))
        assertNotNull(lane.accept(packet(2, 2, 38, 1, 137)))
        lane.accept(packet(3, 3, 2, 1, 132, last = false))
        lane.expire()
        assertTrue(lane.waiting)
        assertNull(lane.accept(packet(4, 3, 2, 1, 5)))
        assertNull(lane.accept(packet(5, 4, 2, 1, 5)))
    }

    private fun tiled(strip: Int, seq: Int, ts: Int, vararg payload: Int, last: Boolean = true) =
        packet(seq, ts, *payload, last = last).also { it[11] = (7 + strip).toByte() }
    private fun init4(lane: HpRtp) {
        lane.accept(tiled(0, 10, 1, 96, 1, 255, 255, 0, 3, 64, 1, 9, 0, 3, 66, 1, 8,
            0, 3, 68, 1, 7, 0, 3, 38, 1, 134))!!
    }

    @Test fun onlyDecodedAnchorCandidatesCarryWireOrder() {
        val four = HpRtp(7u, 101u, true)
        init4(four)
        assertNull(four.accept(tiled(1, 77, 1, 2, 1, 0, 0, 137))!!.anchorOrder)
        assertEquals(1, four.accept(tiled(0, 11, 2, 2, 1, 0, 1, 137))!!.anchorOrder)
        lane.accept(parameters(1))
        assertNull(lane.accept(packet(2, 2, 38, 1, 131))!!.anchorOrder)
    }

    @Test fun stripsUseOneChainAndPerSourceSequenceNumbers() {
        val four = HpRtp(7u, 101u, true)
        init4(four)
        val p = four.accept(tiled(1, 77, 1, 2, 1, 0, 0, 137))!!
        assertEquals(1, p.strip)
        assertEquals(1, p.desktop)
        assertArrayEquals(byteArrayOf(0,0,0,1,2,1,137.toByte()), p.bytes)
        assertNull(four.accept(tiled(3, 987, 1, 98, 1, 129, 0, 1, 134, last = false)))
        val q = four.accept(tiled(3, 988, 1, 98, 1, 65, 0, 1, 7))!!
        assertArrayEquals(byteArrayOf(0,0,0,1,2,1,134.toByte(),7), q.bytes)
        assertFalse(four.waiting)
        assertNotNull(four.accept(tiled(1, 78, 2, 2, 1, 0, 2, 136)))
        assertNull(four.accept(tiled(2, 56, 2, 2, 1, 0, 4, 135)))
        assertTrue(four.waiting)
        assertNotNull(four.accept(tiled(0, 15, 3, 38, 1, 0, 5, 136)))
        assertFalse(four.waiting)
    }

    @Test fun lossAtMarkerCanPreserveRecoveryIdr() {
        val four = HpRtp(7u, 101u, true)
        init4(four)
        val epoch = four.generation
        assertNull(four.accept(tiled(1, 2, 2, 98, 1, 147, 0, 4, 137, last = false)))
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
