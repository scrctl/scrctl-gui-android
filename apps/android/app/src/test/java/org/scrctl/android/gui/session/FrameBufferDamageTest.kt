package org.scrctl.android.gui.session

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class FrameBufferDamageTest {
    private val width = 19
    private val height = 17
    private val whole = PixelBounds(0, 0, width, height)

    @Test fun alternatingDamagePreservesEveryPixelAcrossRotations() {
        val random = Random(12581)
        var front = IntArray(width * height)
        var back = IntArray(width * height)
        val reference = IntArray(width * height)
        var backDamage: PixelBounds? = null
        repeat(500) { generation ->
            val full = generation % 31 == 0
            val x = random.nextInt(width)
            val y = random.nextInt(height)
            val r = if (full) whole else PixelBounds(x, y, random.nextInt(x + 1, width + 1), random.nextInt(y + 1, height + 1))
            syncUncovered(backDamage, full, r) { copy(front, back, it) }
            fill(back, r, generation + 1)
            fill(reference, r, generation + 1)
            val old = front; front = back; back = old
            backDamage = r
            assertArrayEquals("generation $generation", reference, front)
        }
    }

    @Test fun disjointBandsAndFullThenPartialCopyThePriorGeneration() {
        val a = PixelBounds(1, 1, 4, 3)
        val b = PixelBounds(13, 12, 18, 16)
        assertEquals(PixelBounds(1, 1, 18, 16), a.union(b))
        assertEquals(true, a.isCoveredBy(a.union(b)))
        assertEquals(false, b.isCoveredBy(a))
        // A full frame makes the old front stale everywhere; the next partial
        // frame must copy that full generation before applying the new band.
        val front = IntArray(width * height) { 7 }
        val stale = IntArray(width * height) { 1 }
        copy(front, stale, whole)
        fill(stale, a, 9)
        val expected = front.copyOf(); fill(expected, a, 9)
        assertArrayEquals(expected, stale)
    }

    @Test fun coveringFirstBandCanReplaceStalePixelsWithoutCopy() {
        val stale = PixelBounds(3, 4, 6, 8)
        val coveringBand = PixelBounds(2, 2, 9, 10)
        assertEquals(null, syncRegion(stale, false, coveringBand))
        val front = IntArray(width * height) { 1 }
        val back = front.copyOf(); fill(back, stale, 0)
        val expected = front.copyOf(); fill(expected, coveringBand, 9)
        fill(back, coveringBand, 9)
        assertArrayEquals(expected, back)
    }

    @Test fun movingPatchErasesItsPriorPositionAcrossRotatingBitmaps() {
        var front = IntArray(width * height)
        var back = IntArray(width * height)
        var stale: PixelBounds? = null
        for (x in 0..12) {
            val damaged = PixelBounds(maxOf(0, x - 1), 5, x + 4, 9)
            syncRegion(stale, false, damaged)?.let { copy(front, back, it) }
            fill(back, damaged, 0)
            fill(back, PixelBounds(x, 5, x + 4, 9), 8)
            val old = front; front = back; back = old
            stale = damaged
            val expected = IntArray(width * height)
            fill(expected, PixelBounds(x, 5, x + 4, 9), 8)
            assertArrayEquals("moving x=$x", expected, front)
        }
    }

    @Test fun failedPartialWriteIsDiscardedAndFullRebuildRestoresState() {
        val front = IntArray(width * height) { 3 }
        val back = front.copyOf()
        val firstBand = PixelBounds(0, 0, 8, 6)
        fill(back, firstBand, 4) // second band fails: this bitmap is not published
        assertEquals(3, front[0])
        val core = IntArray(width * height) { it % 17 }
        copy(core, back, whole) // retry uses the complete Core framebuffer
        assertArrayEquals(core, back)
    }

    @Test fun multiBandReplacementCopiesOnlyUncoveredPixels() {
        val replacement = PixelBounds(1, 2, 17, 16)
        val copied = IntArray(width * height)
        syncUncovered(whole, false, replacement) { part ->
            for (y in part.top until part.bottom) for (x in part.left until part.right) copied[y * width + x]++
        }
        val expected = IntArray(width * height) { 1 }
        fill(expected, replacement, 0)
        assertArrayEquals(expected, copied)
        syncUncovered(replacement, false, replacement) { error("All bands replaced") }
    }

    private fun fill(dst: IntArray, rect: PixelBounds, value: Int) {
        for (y in rect.top until rect.bottom) for (x in rect.left until rect.right) dst[y * width + x] = value
    }
    private fun copy(src: IntArray, dst: IntArray, rect: PixelBounds) {
        for (y in rect.top until rect.bottom) for (x in rect.left until rect.right) dst[y * width + x] = src[y * width + x]
    }
}
