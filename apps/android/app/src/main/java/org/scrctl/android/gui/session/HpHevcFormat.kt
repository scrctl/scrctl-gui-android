package org.scrctl.android.gui.session

/** Small SPS summary for failures. Never log packet contents or picture data. */
internal data class HpHevcFormat(
    val width: Int, val height: Int, val chroma: Int, val depth: Int,
) {
    val label: String
        get() = "$width × $height · ${listOf("4:0:0", "4:2:0", "4:2:2", "4:4:4")[chroma]} · $depth-bit"

    companion object {
        // The reassembler produces a single SPS with a four-byte Annex B prefix.
        fun parse(sps: ByteArray): HpHevcFormat? {
            if (sps.size !in 20..65536 || sps[4].toInt() and 126 != 66) return null
            val payload = ByteArray(sps.size - 6)
            var size = 0
            var zeros = 0
            for (i in 6 until sps.size) {
                val value = sps[i]
                if (zeros == 2 && value == 3.toByte()) {
                    zeros = 0
                    continue
                }
                payload[size++] = value
                zeros = if (value == 0.toByte()) zeros + 1 else 0
            }
            return try {
                val bits = Bits(payload, size * 8)
                bits.skip(4)
                val layers = bits.read(3)
                if (layers > 6) return null
                bits.skip(1 + 96) // nesting flag and general profile_tier_level
                val flags = IntArray(layers) { bits.read(2) }
                if (layers != 0) bits.skip(2 * (8 - layers))
                for (flag in flags) {
                    if (flag and 2 != 0) bits.skip(88)
                    if (flag and 1 != 0) bits.skip(8)
                }
                if (bits.ue() > 15) return null
                val chroma = bits.ue()
                if (chroma > 3) return null
                if (chroma == 3) bits.skip(1)
                val width = bits.ue()
                val height = bits.ue()
                if (bits.read(1) != 0) repeat(4) { bits.ue() }
                val depth = bits.ue() + 8
                if (width == 0 || height == 0 || depth > 16) return null
                HpHevcFormat(width, height, chroma, depth)
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }

    private class Bits(val bytes: ByteArray, val end: Int) {
        var pos = 0
        fun skip(count: Int) {
            require(count <= end - pos)
            pos += count
        }
        fun read(count: Int): Int {
            require(count <= end - pos)
            var result = 0
            repeat(count) {
                val bit = (bytes[pos / 8].toInt() ushr (7 - pos % 8)) and 1
                result = (result shl 1) or bit
                pos++
            }
            return result
        }
        fun ue(): Int {
            var zeros = 0
            while (read(1) == 0) require(++zeros <= 16)
            return (1 shl zeros) - 1 + read(zeros)
        }
    }
}
