package org.scrctl.android.gui.ui.session

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.viewinterop.AndroidView
import org.scrctl.android.gui.session.UniFfiRemoteSession

@Composable
internal fun SessionTexture(
    session: org.scrctl.android.gui.session.RemoteSession,
    destination: Rect,
    modifier: Modifier,
): Boolean {
    fun attach(surface: Surface?) {
        when (session) {
            is UniFfiRemoteSession -> session.setVulkanSurface(surface)
            is org.scrctl.android.gui.session.HpRemoteSession -> session.setSurface(surface)
            else -> error("Session has no texture renderer")
        }
    }
    var receivedBuffer by remember(session) { mutableStateOf(false) }
    key(session) {
        AndroidView(
            modifier = modifier,
            factory = { context ->
                FrameTextureView(context).apply {
                    isOpaque = false
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                            (session as? org.scrctl.android.gui.session.HpRemoteSession)?.screen(width, height)
                            receivedBuffer = false
                            if (session is org.scrctl.android.gui.session.HpRemoteSession &&
                                session.restoreAfterPicker(this@apply)) return
                            attach(Surface(texture))
                        }

                        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
                            (session as? org.scrctl.android.gui.session.HpRemoteSession)?.screen(width, height)
                            // The decoder owns its buffer dimensions through view resizes.
                            if (session !is UniFfiRemoteSession) return
                            receivedBuffer = false
                            attach(Surface(texture))
                        }

                        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                            receivedBuffer = false
                            if (session is org.scrctl.android.gui.session.HpRemoteSession &&
                                session.retainForPicker(texture)) return false
                            attach(null)
                            return true
                        }

                        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
                            (session as? org.scrctl.android.gui.session.HpRemoteSession)?.textureUpdated()
                            receivedBuffer = true
                        }
                    }
                }
            },
            update = { it.destination = destination },
        )
    }
    return receivedBuffer
}

private class FrameTextureView(context: Context) : TextureView(context) {
    var destination: Rect = Rect.Zero
        set(value) {
            if (field == value) return
            field = value
            updateTransform()
        }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        updateTransform()
    }

    private fun updateTransform() {
        if (width <= 0 || height <= 0) return
        setTransform(Matrix().apply {
            setScale(destination.width / width, destination.height / height)
            postTranslate(destination.left, destination.top)
        })
    }
}
