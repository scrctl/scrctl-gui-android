package org.scrctl.android.gui.session

/** AVC expects separate SPS and PPS buffers. HEVC expects one VPS/SPS/PPS buffer. */
internal class SunshineCsd(val first: ByteArray, val second: ByteArray?) {
    fun matches(other: SunshineCsd) =
        first.contentEquals(other.first) && second.contentEquals(other.second)

    companion object {
        /** Inspect only the prefix of an Annex B sync frame, never copy the slice data. */
        fun read(bytes: ByteArray, hevc: Boolean): SunshineCsd? {
            fun startCodeEnd(from: Int): Int {
                for (i in from + 2 until bytes.size) {
                    if (bytes[i].toInt() == 1 && bytes[i - 1].toInt() == 0 && bytes[i - 2].toInt() == 0) {
                        return i
                    }
                }
                return -1
            }
            val sets = arrayOfNulls<ByteArray>(if (hevc) 3 else 2)
            var marker = startCodeEnd(0)
            while (marker >= 0 && marker + 1 < bytes.size) {
                val start = marker + 1
                val head = bytes[start].toInt() and 0xff
                val type = if (hevc) (head shr 1) and 63 else head and 31
                if (if (hevc) type < 32 else type in 1..5) break
                marker = startCodeEnd(start)
                val index = if (hevc) type - 32 else type - 7
                if (index !in sets.indices) continue
                var end = if (marker < 0) bytes.size else marker - 2
                while (end > start && bytes[end - 1].toInt() == 0) end--
                val size = end - start
                if (size <= (if (hevc) 2 else 1) || size > 65536) return null
                sets[index] = ByteArray(4 + size).also {
                    it[3] = 1
                    bytes.copyInto(it, 4, start, end)
                }
            }
            val a = sets[0] ?: return null
            val b = sets[1] ?: return null
            if (!hevc) return SunshineCsd(a, b)
            return SunshineCsd(a + b + (sets[2] ?: return null), null)
        }
    }
}

/** Core owns network-loss recovery. Only local decoder or Surface loss requests another IDR. */
internal class SunshineVideoState {
    private var paused = false
    private var requestAt: Long? = null
    private var attempts = 0
    private var submittedAt: Long? = null
    private var submissions = 0
    private var lastPts = -1L
    private var firstPts = 0L

    private var visible = false
    val canControl get() = visible && !paused
    val needsSync get() = lastPts < firstPts

    fun pause(value: Boolean) {
        paused = value
        if (value) reset()
    }

    fun reset(requestFrom: Long? = null) {
        visible = false
        firstPts = lastPts + 1
        submissions = 0
        submittedAt = null
        attempts = 0
        requestAt = requestFrom
    }

    fun requestDue(now: Long): Boolean {
        val due = requestAt ?: return false
        if (paused || now < due || attempts >= 4) return false
        requestAt = now + (500L shl attempts++)
        return true
    }

    fun submitted(now: Long, remotePts: ULong): Long {
        requestAt = null
        if (submissions++ == 0) submittedAt = now
        // The sender's clock may jump or repeat. MediaCodec must receive a distinct timestamp
        // for each picture so outputs from before a network gap can be discarded.
        lastPts = maxOf(lastPts + 1, remotePts.toLong())
        return lastPts
    }

    fun output(pts: Long): Boolean {
        if (pts < firstPts || pts > lastPts) return false
        visible = true
        submissions = 0
        submittedAt = null
        return true
    }

    // A quiet desktop can leave a single delta pending, but the first IDR must produce output.
    fun stalled(now: Long) = submittedAt?.let {
        submissions >= 3 && now - it >= 1000 || !visible && now - it >= 2000
    } == true
}
