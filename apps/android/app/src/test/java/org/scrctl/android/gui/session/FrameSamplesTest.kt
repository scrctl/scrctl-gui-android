package org.scrctl.android.gui.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameSamplesTest {
    @Test fun sampleGridIsBoundedAndStable() {
        val samples = FrameSamples()
        for (width in listOf(1, 64, 1979, 4096, 65535)) {
            for (height in listOf(1, 3, 2478, 65535)) {
                samples.observe(width, height) { pixels, rows ->
                    assertTrue(pixels.size <= 65536)
                    assertTrue(rows <= 32)
                    val lines = (0 until rows).map { diagnosticRow(it, rows, height) }
                    assertEquals(rows, lines.distinct().size)
                    assertTrue(lines.all { it in 0 until height })
                    true
                }
            }
        }
    }

    @Test fun missesAndIdenticalSubmissionsDoNotInventFrames() {
        val samples = FrameSamples()
        fun read(value: Int, ok: Boolean = true) = samples.observe(1979, 2478) { pixels, _ ->
            pixels.fill(value)
            ok
        }
        assertEquals(true, read(1))
        assertNull(read(2, false))
        assertEquals(false, read(1))
        assertEquals(true, read(2))
        assertEquals(false, read(2))
        assertEquals(true, samples.observe(20, 20) { pixels, _ -> pixels.fill(2); true })
    }
}
