package org.scrctl.android.gui.session

import android.content.Context
import android.content.pm.PackageManager
import android.view.Surface
import java.nio.ByteBuffer

internal object NativeVulkanSurface {
    private val libraryLoaded by lazy {
        try {
            System.loadLibrary("scrctl_vulkan_surface")
            true
        } catch (_: LinkageError) {
            false
        }
    }

    fun isAvailable(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION) &&
            libraryLoaded

    external fun create(surface: Surface): Long
    external fun destroy(handle: Long)
    external fun registerDecoder(handle: Long): Long
    external fun discardDecoder(token: Long)
    external fun presentDecoded(
        handle: Long, sequence: Long, left: Int, top: Int, width: Int, height: Int,
    ): Boolean
    external fun submitPixels(
        handle: Long,
        pixels: ByteBuffer,
        left: Int,
        top: Int,
        width: Int,
        height: Int,
        desktopW: Int,
        desktopH: Int,
    ): Boolean
    external fun present(handle: Long): Boolean
}
