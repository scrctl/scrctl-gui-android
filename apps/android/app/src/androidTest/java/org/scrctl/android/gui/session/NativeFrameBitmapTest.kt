package org.scrctl.android.gui.session

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeFrameBitmapTest {
    @Test
    fun vectorBlocksAndTailMatchSetPixels() {
        val width = 35
        val height = 5
        val expected = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val actual = expected.copy(Bitmap.Config.ARGB_8888, true)
        val colors = IntArray(width * height) { i ->
            Color.argb(if (i % width < 16) 255 else (i * 17) and 255,
                (i * 79) and 255, (i * 53) and 255, (i * 73) and 255)
        }
        val region = ByteBuffer.allocateDirect(colors.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        region.asIntBuffer().put(colors)
        expected.setPixels(colors, 0, width, 0, 0, width, height)
        assertTrue(NativeFrameBitmap.write(actual, 0, 0, width, height, region))
        for (y in 0 until height) {
            for (x in 0 until width) assertEquals(expected.getPixel(x, y), actual.getPixel(x, y))
        }
    }

    @Test
    fun directSubrectangleMatchesSetPixelsAndMarksBitmapChanged() {
        val expected = Bitmap.createBitmap(5, 4, Bitmap.Config.ARGB_8888)
        expected.eraseColor(Color.MAGENTA)
        val actual = expected.copy(Bitmap.Config.ARGB_8888, true)
        val colors = intArrayOf(Color.RED, Color.BLUE, 0x7f2152e3, Color.TRANSPARENT)
        val source = ByteBuffer.allocateDirect(5 + colors.size * 4)
        source.position(5)
        val region = source.slice().order(ByteOrder.LITTLE_ENDIAN)
        region.asIntBuffer().put(colors)
        expected.setPixels(colors, 0, 2, 1, 1, 2, 2)
        val before = actual.generationId
        assertTrue(NativeFrameBitmap.write(actual, 1, 1, 2, 2, region))
        assertNotEquals(before, actual.generationId)
        for (y in 0 until actual.height) {
            for (x in 0 until actual.width) assertEquals(expected.getPixel(x, y), actual.getPixel(x, y))
        }
        assertFalse(NativeFrameBitmap.write(actual, 4, 3, 2, 2, region))
        assertFalse(NativeFrameBitmap.write(actual, 0, 0, 1, 1, region))
    }
}
