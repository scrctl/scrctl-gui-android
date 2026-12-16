package org.scrctl.android.gui.session

import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.DataInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HpSoftwareTest {
    // Four neutral x265 yuv444p strips (Y = 40, 90, 155, 210), no B frames.
    // Big-endian length + plain mode 7 RTP packet. No captured session data.
    @Test fun fourStripsDecodeInOrderWithoutReorderingTheDesktop() {
        assumeTrue(org.scrctl.android.gui.BuildConfig.HP_SOFTWARE_HEVC && Build.SUPPORTED_ABIS.first() == "arm64-v8a")
        val lane = HpRtp(7u, 101u, true)
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        DataInputStream(assets.open("hp-four-strips.bin")).use { stream ->
            ImageReader.newInstance(3840, 544, PixelFormat.RGBA_8888, 3).use { reader ->
                HpSoftware.Decoder(reader.surface).use { decoder ->
                    for (strip in 0..3) {
                        var picture: HpRtp.Picture? = null
                        while (picture == null) {
                            val bytes = ByteArray(stream.readInt().also { require(it in 14..65535) })
                            stream.readFully(bytes)
                            picture = lane.accept(bytes)
                        }
                        assertTrue(HpSoftware.supports(lane.format))
                        assertEquals(strip, picture.strip)
                        val pts = strip + 1L
                        decoder.push(picture, pts)
                        assertEquals(pts, decoder.pop())
                        assertEquals(0L, decoder.pop())
                        checkNotNull(reader.acquireNextImage()).use { image ->
                            val red = image.planes[0].buffer.get(0).toInt() and 255
                            assertEquals(listOf(28, 86, 162, 226)[strip].toDouble(), red.toDouble(), 12.0)
                        }
                    }
                }
            }
        }
    }
}
