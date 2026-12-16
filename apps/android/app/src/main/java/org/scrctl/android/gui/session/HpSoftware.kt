package org.scrctl.android.gui.session

import android.view.Surface

/** ARM64 decoder for 8-bit 4:4:4 strips. All calls run on the compositor thread. */
internal object HpSoftware {
    const val NAME = "FFmpeg HEVC"
    private val loaded by lazy {
        try {
            System.loadLibrary("scrctl_hp_hevc")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    fun supports(format: HpHevcFormat?) = format == HpHevcFormat(HpDesktop.WIDTH, HpDesktop.ROWS, 3, 8) && loaded

    private external fun create(surface: Surface): Long
    private external fun send(id: Long, packet: ByteArray, pts: Long): Boolean
    private external fun receive(id: Long): Long
    private external fun dispose(id: Long)

    class Decoder(surface: Surface) : AutoCloseable {
        private var id = create(surface).also { check(it != 0L) }
        fun push(frame: HpRtp.Picture, pts: Long) {
            val data = if (frame.sync) frame.config + frame.bytes else frame.bytes
            check(send(id, data, pts))
        }
        fun pop(): Long = receive(id).also { check(it >= 0L) }
        override fun close() {
            dispose(id)
            id = 0
        }
    }
}
