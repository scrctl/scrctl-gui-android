package org.scrctl.android.gui.session

import java.io.ByteArrayOutputStream

/** Reassembles one RFC 7798 lane after SRTP authentication in Core. */
internal class HpRtp(private val ssrc: UInt, private val payload: UByte, private val tiled: Boolean = false) {
    data class Picture(val bytes: ByteArray, val config: ByteArray, val sync: Boolean, val strip: Int, val desktop: Int, val reference: Boolean, val anchorOrder: Int?)

    private val bytes = object : ByteArrayOutputStream() {
        fun validHeader(offset: Int) = count - offset >= 7 &&
            buf[offset + 4].toInt() and 128 == 0 && buf[offset + 5].toInt() and 7 != 0
        fun startsPicture(offset: Int) = buf[offset + 6].toInt() and 128 != 0

        fun takeParameter(offset: Int): ByteArray {
            val parameter = buf.copyOfRange(offset, count)
            count = offset
            return parameter
        }
    }
    private val parts = arrayOfNulls<ByteArray>(3)
    var format: HpHevcFormat? = null
        private set
    private val pending = arrayOfNulls<ByteArray>(3)
    private val next = IntArray(if (tiled) 4 else 1) { -1 }
    private var lastStrip = -1
    private var strip = -1
    private var nextOrder = -1
    var missingPackets = 0L
        private set
    var generation = 0L
        private set
    private var stamp: Int? = null
    private var fragment = -1
    private var fragmentOffset = 0
    private var picture = false
    private var sync = false
    private var reference = false
    private var finished = true
    var waiting = true
        private set

    private fun ByteArray.u(i: Int) = this[i].toInt() and 255
    private fun ByteArray.short(i: Int) = (u(i) shl 8) or u(i + 1)
    private fun ByteArray.int(i: Int) = (short(i) shl 16) or short(i + 2)

    fun lost() {
        generation++
        finished = true
        waiting = true
        bytes.reset()
        pending.fill(null)
    }

    fun expire() {
        if (!finished) lost()
    }

    fun accept(packet: ByteArray): Picture? = with(packet) {
        if (size !in 14..65535 || u(0) ushr 6 != 2 || (u(1) and 127) != payload.toInt()) return null
        val lane = (int(8).toUInt() - ssrc).toInt()
        if (lane !in next.indices) return null
        val seq = short(2)
        val gap = if (next[lane] < 0) 0 else (seq - next[lane]) and 65535
        if (gap >= 32768) return null
        next[lane] = (seq + 1) and 65535
        val time = int(4)
        if (time != stamp) lastStrip = -1
        if (gap > 0) {
            missingPackets += gap.toLong()
            lost()
        }
        if (time != stamp || strip != lane) {
            expire()
            if (lane <= lastStrip || (time == stamp && lane < strip)) return reject()
            strip = lane
            bytes.reset()
            pending.fill(null)
            stamp = time
            fragment = -1
            picture = false
            sync = false
            finished = false
        }
        if (finished) return null
        var start = 12 + (u(0) and 15) * 4
        var end = size
        if (u(0) and 32 != 0) {
            val padding = u(end - 1)
            if (padding == 0) return reject()
            end -= padding
        }
        if (u(0) and 16 != 0) {
            if (start + 4 > end) return reject()
            start += 4 + short(start + 2) * 4
        }
        if (start + 2 > end || bytes.size() + 2 * size > 4 * 1024 * 1024) return reject()
        val marker = (u(1) and 128) != 0
        var anchorOrder: Int? = null
        if (tiled) {
            // Mode 7 adds the shared 16-bit picture order after the NAL or FU header.
            val header = if (((u(start) shr 1) and 63) == 49) 3 else 2
            if (start + header + 2 >= end) return reject()
            if (marker) {
                val order = short(start + header)
                if (lane == 0) anchorOrder = order
                if (nextOrder >= 0 && order != nextOrder) {
                    // Keep an intact IDR that immediately follows a missing picture.
                    waiting = true
                    generation++
                    for (i in next.indices) if (i != lane) next[i] = -1
                }
                nextOrder = (order + 1) and 65535
            }
            // Move only the header over the extra field. Packet ownership is local.
            packet.copyInto(packet, start + 2, start, start + header)
            start += 2
        }
        if (!append(packet, start, end)) return reject()
        if (!marker) return null
        lastStrip = lane
        if (fragment >= 0) return reject()
        finished = true
        for (i in parts.indices) pending[i]?.let {
            if (!it.contentEquals(parts[i])) {
                if (i == 1) format = HpHevcFormat.parse(it)
                if (!waiting) generation++
                waiting = true
            }
            parts[i] = it
        }
        if (!picture || (waiting && !sync) || parts.any { it == null }) return null
        waiting = false
        Picture(bytes.toByteArray(), parts[0]!! + parts[1]!! + parts[2]!!, sync, lane, time, reference, anchorOrder)
    }

    private fun reject(): Picture? {
        lost()
        return null
    }

    private fun append(p: ByteArray, start: Int, end: Int): Boolean = with(p) {
        val kind = (u(start) shr 1) and 63
        if (fragment >= 0 && kind != 49) return false
        when (kind) {
            in 0..47 -> nal(p, start, end)
            48 -> {
                var i = start + 2
                var count = 0
                while (i < end) {
                    if (end - i < 2) return false
                    val length = short(i)
                    i += 2
                    if (length < 2 || length > end - i || !nal(p, i, i + length)) return false
                    count++
                    i += length
                }
                count >= 2
            }
            49 -> {
                if (end - start < 4) return false
                val flags = u(start + 2)
                val type = flags and 63
                if (type >= 48 || flags and 192 == 192) return false
                val header = (short(start) and 0x81ff) or (type shl 9)
                if (flags and 128 != 0) {
                    if (fragment >= 0) return false
                    fragment = header
                    fragmentOffset = bytes.size()
                    bytes.write(prefix)
                    bytes.write(header ushr 8)
                    bytes.write(header)
                } else if (header != fragment) return false
                bytes.write(p, start + 3, end - start - 3)
                if (flags and 64 != 0) {
                    fragment = -1
                    return complete(type, fragmentOffset)
                }
                true
            }
            else -> false
        }
    }

    private fun nal(p: ByteArray, start: Int, end: Int): Boolean {
        val offset = bytes.size()
        bytes.write(prefix)
        bytes.write(p, start, end - start)
        return complete((p.u(start) shr 1) and 63, offset)
    }

    private fun complete(type: Int, offset: Int): Boolean {
        if (type >= 48 || !bytes.validHeader(offset)) return false
        if (type in 32..34) {
            if (picture) return false
            if (bytes.size() - offset > 65536 || pending[type - 32] != null) return false
            // MediaCodec receives the Annex B parameter sets in csd-0 exactly once.
            pending[type - 32] = bytes.takeParameter(offset)
        }
        if (type < 32) {
            // The first VCL NAL must start a picture. After loss, a later IDR
            // slice must never allow a partial picture into the prediction chain.
            if (bytes.startsPicture(offset) == picture) return false
            if (!picture) {
                sync = type in 16..21
                reference = sync || (type in 1..9 && type % 2 == 1)
            }
            picture = true
        }
        return true
    }

    private companion object {
        val prefix = byteArrayOf(0, 0, 0, 1)
    }
}
