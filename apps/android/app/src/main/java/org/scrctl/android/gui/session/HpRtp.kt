package org.scrctl.android.gui.session

import java.io.ByteArrayOutputStream

/** Reassembles one RFC 7798 lane after SRTP authentication in Core. */
internal class HpRtp(private val ssrc: UInt, private val payload: UByte) {
    data class Picture(val bytes: ByteArray, val config: ByteArray, val sync: Boolean)

    private val bytes = ByteArrayOutputStream()
    private val parts = arrayOfNulls<ByteArray>(3)
    private val pending = arrayOfNulls<ByteArray>(3)
    private var next = -1
    private var stamp: Int? = null
    private var fragment = -1
    private var fragmentOffset = 0
    private var picture = false
    private var sync = false
    private var finished = true
    var waiting = true
        private set

    private fun ByteArray.u(i: Int) = this[i].toInt() and 255
    private fun ByteArray.short(i: Int) = (u(i) shl 8) or u(i + 1)
    private fun ByteArray.int(i: Int) = (short(i) shl 16) or short(i + 2)

    fun lost() {
        finished = true
        waiting = true
        bytes.reset()
        pending.fill(null)
    }

    fun expire() {
        if (!finished) lost()
    }

    fun accept(packet: ByteArray): Picture? = with(packet) {
        if (size !in 14..65535 || u(0) ushr 6 != 2 || (u(1) and 127) != payload.toInt() ||
            int(8).toUInt() != ssrc) return null
        val seq = short(2)
        val gap = if (next < 0) 0 else (seq - next) and 65535
        if (gap >= 32768) return null
        next = (seq + 1) and 65535
        val time = int(4)
        if (gap > 0) lost()
        if (time != stamp) {
            expire()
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
        if (start + 2 > end || bytes.size() + 2 * size > 4 * 1024 * 1024 ||
            !append(packet, start, end)) return reject()
        if (u(1) and 128 == 0) return null
        if (fragment >= 0) return reject()
        finished = true
        for (i in parts.indices) pending[i]?.let {
            if (!it.contentEquals(parts[i])) waiting = true
            parts[i] = it
        }
        if (!picture || (waiting && !sync) || parts.any { it == null }) return null
        waiting = false
        Picture(bytes.toByteArray(), parts[0]!! + parts[1]!! + parts[2]!!, sync)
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
        if (type >= 48) return false
        if (type in 32..34) {
            if (bytes.size() - offset > 65536 || pending[type - 32] != null) return false
            pending[type - 32] = bytes.toByteArray().copyOfRange(offset, bytes.size())
        }
        if (type < 32) picture = true
        if (type in 16..21) sync = true
        return true
    }

    private companion object {
        val prefix = byteArrayOf(0, 0, 0, 1)
    }
}
