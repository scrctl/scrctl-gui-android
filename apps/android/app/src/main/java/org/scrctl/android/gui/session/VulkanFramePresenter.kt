package org.scrctl.android.gui.session

import android.view.Surface
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import uniffi.rfb_ffi.RemoteSession

internal data class VulkanSubmission(val viewport: SessionEvent.Viewport, val hardwareDecoded: Boolean)

/** Only RFB may attach its decoder, including on a Surface replacement. */
internal class VulkanOutput(enabled: Boolean, spice: Boolean) {
    val presenter = if (enabled) VulkanFramePresenter() else null
    val decoder = presenter.takeUnless { spice }
    val bgraOnly = enabled && spice

    // Local SPICE cropping needs the bitmap clip and offset, not the full-canvas texture.
    fun usesTexture(display: DisplayScreen?): Boolean = presenter != null && display == null
}

/** All native calls run under the session's framebuffer lock. */
internal class VulkanFramePresenter {
    private var surface: Surface? = null
    private var handle = 0L
    private var softwareBaseline = false
    private var decoderSession: RemoteSession? = null
    private var attemptedSession: RemoteSession? = null

    private val _submission = MutableStateFlow<VulkanSubmission?>(null)
    val submission = _submission.asStateFlow()

    fun replaceSurface(next: Surface?) {
        if (surface === next) return
        stop()
        surface = next
        if (next?.isValid == true) handle = NativeVulkanSurface.create(next)
    }

    fun attachDecoder(session: RemoteSession?) {
        if (handle == 0L || session == null || attemptedSession === session) return
        detachDecoder()
        attemptedSession = session
        val token = NativeVulkanSurface.registerDecoder(handle)
        if (token == 0L) return
        if (session.setDctBackend(token.toULong())) {
            decoderSession = session
        } else {
            NativeVulkanSurface.discardDecoder(token)
        }
    }

    fun detachDecoder() {
        decoderSession?.setDctBackend(0uL)
        decoderSession = null
        attemptedSession = null
    }

    fun tryPresentDecoded(sequence: ULong?, viewport: SessionEvent.Viewport): Boolean {
        if (handle == 0L || decoderSession == null || sequence == null) return false
        return NativeVulkanSurface.presentDecoded(
            handle, sequence.toLong(), viewport.x, viewport.y, viewport.width, viewport.height,
        ).also { presented ->
            if (presented) softwareBaseline = false
        }
    }

    fun needsBaseline(viewport: SessionEvent.Viewport): Boolean =
        handle != 0L && (!softwareBaseline || _submission.value?.viewport != viewport)

    fun upload(
        pixels: ByteBuffer, left: Int, top: Int, width: Int, height: Int, bitmapWidth: Int, bitmapHeight: Int,
    ) {
        if (handle == 0L) return
        if (!NativeVulkanSurface.submitPixels(handle, pixels, left, top, width, height, bitmapWidth, bitmapHeight)) {
            stop()
        }
    }

    fun present(viewport: SessionEvent.Viewport, decoded: Boolean) {
        if (handle == 0L) return
        if (decoded || NativeVulkanSurface.present(handle)) {
            softwareBaseline = !decoded
            _submission.value = VulkanSubmission(viewport, decoded)
        } else {
            stop()
        }
    }

    fun reset() {
        softwareBaseline = false
        _submission.value = null
    }

    fun stop() {
        reset()
        detachDecoder()
        if (handle != 0L) NativeVulkanSurface.destroy(handle)
        handle = 0L
        surface?.release()
        surface = null
    }
}
