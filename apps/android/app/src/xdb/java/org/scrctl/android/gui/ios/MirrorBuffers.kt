package org.scrctl.android.gui.ios

import org.scrctl.android.Point
import java.nio.ByteBuffer
import java.nio.ByteOrder

// The returned pixels are borrowed until the next call. Bitmap.createBitmap
// copies them, so the producer can reuse its array without touching the canvas.
internal class MirrorPixels {
    private var scratch = IntArray(0)

    fun unpack(bytes: ByteArray, width: Int, height: Int, stride: Int): IntArray {
        require(width > 0 && height > 0 && stride.toLong() >= width * 4L &&
            stride.toLong() * height == bytes.size.toLong()) { "Invalid XDB video frame" }
        val count = width * height
        if (scratch.size < count) scratch = IntArray(count)
        // A little-endian BGRA word is exactly the ARGB color int Android expects.
        val source = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (stride == width * 4) {
            source.asIntBuffer().get(scratch, 0, count)
        } else if (stride % 4 == 0) {
            val words = source.asIntBuffer()
            for (row in 0 until height) {
                words.position(row * (stride / 4))
                words.get(scratch, row * width, width)
            }
        } else {
            for (row in 0 until height) {
                source.position(row * stride)
                for (x in 0 until width) scratch[row * width + x] = source.int
            }
        }
        return scratch
    }
}

internal data class MirrorTouch(val slot: Int, val point: Point, val down: Boolean, val move: Boolean)

internal class MirrorTouches {
    private val pending = ArrayDeque<MirrorTouch>()

    @Synchronized
    fun add(event: MirrorTouch) {
        if (event.slot !in 0..4) return
        // Only coalesce moves within a batch. A down/up is an ordering barrier.
        if (event.move) {
            for (i in pending.lastIndex downTo 0) {
                if (!pending[i].move) break
                if (pending[i].slot == event.slot) {
                    pending.removeAt(i)
                    break
                }
            }
        }
        pending.addLast(event)
    }

    @Synchronized
    fun take(): List<MirrorTouch> = pending.toList().also { pending.clear() }

    @Synchronized
    fun clear() = pending.clear()
}
