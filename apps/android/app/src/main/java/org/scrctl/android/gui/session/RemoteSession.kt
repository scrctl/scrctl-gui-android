package org.scrctl.android.gui.session

import android.content.Context
import android.graphics.Bitmap
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.ConnectionStore
import org.scrctl.android.gui.data.FrameUpdateMode
import org.scrctl.android.gui.data.FrameUpdatePolicy
import org.scrctl.android.gui.data.QualityPreset
import org.scrctl.android.gui.data.SshKey
import kotlinx.coroutines.flow.Flow

enum class MacSessionChoice { Personal, Share, Guest }

/** RFB uses transient wheel buttons. SPICE uses signed ticks, preserving held buttons. */
enum class WheelStep(val mask: Int, val stepsX: Int, val stepsY: Int) {
    Up(1 shl 3, 0, -1),
    Down(1 shl 4, 0, 1),
    Left(1 shl 5, -1, 0),
    Right(1 shl 6, 1, 0),
}

/**
 * Everything the UI needs from a remote session. Implementations may be fakes while
 * the Rust core is under construction; the UI only depends on this contract.
 *
 * Pointer coordinates are remote framebuffer pixels. The button mask follows RFB:
 * bit 0 is the primary button, bit 1 secondary, bit 2 middle. Keys use X11 keysyms.
 */
interface RemoteSession {
    val events: Flow<SessionEvent>

    suspend fun connect(macSessionChoice: MacSessionChoice? = null)

    /**
     * Restarts the transport after it went stale, e.g. when the app returns from
     * the background. Implementations must keep the same instance and event flow.
     */
    suspend fun reconnect()

    /** Called synchronously from the activity lifecycle, including while Compose is stopped. */
    fun setForeground(visible: Boolean, transferring: Boolean) = Unit

    /** Update the credential baseline only after this session's own opt-in save succeeded. */
    fun loginSaved() = Unit

    /** Request a complete picture within the current display subscription. */
    suspend fun requestRecoveryFrame()

    /** Close only the stalled transport so the existing retry flow can reopen it. */
    suspend fun failStalledTransport(lastObservedFrame: Long, stillStalled: () -> Boolean): Boolean

    val lastUserInputAt: Long?
    fun lastUploadProgressAt(handle: Int): Long?

    suspend fun disconnect()

    /** Saves the latest complete remote desktop before the app leaves the foreground. */
    suspend fun checkpointPreview()

    /** Releases the transport for good; the instance is not reusable afterwards. */
    fun close()

    fun setObserveMode(enabled: Boolean)

    fun sendPointer(x: Int, y: Int, buttonMask: Int)

    fun sendWheel(x: Int, y: Int, step: WheelStep) {
        sendPointer(x, y, step.mask)
        sendPointer(x, y, 0)
    }

    fun releaseHeldInput()

    fun sendKey(keysym: Int, pressed: Boolean)

    /** Bound to the current transport and control mode. Never follows a reconnect. */
    fun keyboardInput(): KeyboardInput? = null

    suspend fun sendClipboard(text: String, automatic: Boolean = false)

    suspend fun setClipboardSharing(enabled: Boolean)

    /** False for push-only servers. A fresh reply arrives as RemoteClipboard. */
    suspend fun requestClipboard(): Boolean

    suspend fun copyRegion(x: Int, y: Int, width: Int, height: Int): ByteArray

    suspend fun setQuality(quality: QualityPreset)

    suspend fun setFrameUpdatePolicy(policy: FrameUpdatePolicy): FrameUpdateMode

    fun setFrameDiagnosticsEnabled(enabled: Boolean) = Unit

    fun trafficBytes(): Pair<Long, Long>? = null
    fun frameDiagnostics(): FrameDiagnostics? = null

    /**
     * Crops the local bitmap to the visible framebuffer region and samples
     * it for an on-screen width of [screenPixelWidth] pixels.
     */
    suspend fun setViewport(x: Int, y: Int, width: Int, height: Int, screenPixelWidth: Int)

    /** Plays until cancelled or the guest audio stream ends. */
    suspend fun playSpiceAudio()

    /** Binds a picker result to the current controlling transport before the picker opens. */
    fun spiceUploadTarget(): SpiceUploadTarget?

    fun nextTransferHandle(): Int

    suspend fun announceUpload(handle: Int, fileUrls: List<String>)

    suspend fun uploadDestination(handle: Int, folder: String)

    suspend fun uploadSummary(handle: Int, totalBytes: Long, files: Int, directories: Int)

    suspend fun uploadEntry(handle: Int, entry: TransferEntry)

    suspend fun uploadData(handle: Int, chunk: ByteArray)

    suspend fun uploadComplete(handle: Int)

    suspend fun cancelTransfer(handle: Int)

    suspend fun startDragOut(handle: Int)

    suspend fun requestDownload(handle: Int, path: String)

    suspend fun startDownload(handle: Int, path: String, root: String)

    suspend fun requestCurtainMode(enabled: Boolean)

    suspend fun setDesktopSize(width: Int, height: Int): Boolean = false
    suspend fun selectDisplay(displayId: Int?)
}

data class DisplayScreen(
    val id: Int,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val flags: Int,
)

enum class TransferEntryKind { File, Directory, Symlink }

/** Metadata for one file, directory or symlink in an Apple file transfer. */
data class TransferEntry(
    val kind: TransferEntryKind,
    val name: String,
    val dataSize: Long,
    val resourceSize: Long,
    val mode: Int,
    val nesting: Int,
    val created: Long,
    val accessed: Long,
    val changed: Long,
    val modified: Long,
    val finderInfo: ByteArray,
    val linkTarget: String?,
)

enum class CredentialChallenge {
    MissingUsername, MissingPassword, Rejected, MacCredentials, MacGuestRejected;

    val offersMacGuestAccess: Boolean get() = this == MacCredentials || this == MacGuestRejected
    val requiresUsername: Boolean get() = this == MissingUsername || offersMacGuestAccess
}

data class FrameDiagnostics(
    val received: Long,
    val published: Long,
    val pendingTcpBytes: Long?,
    val receivedBytes: Long,
    val coalescedUpdates: Long,
    val livePauseCount: Long,
    val livePaused: Boolean?,
    val recentPixelEncodings: List<String>,
)

sealed interface SessionEvent {
    /** Temporary picture loss is independent of the selected observe mode. */
    data class InputSuspended(val suspended: Boolean) : SessionEvent
    data object MacSessionChoiceRequired : SessionEvent
    data object Connecting : SessionEvent
    /** The transport was intentionally released. Keep this session's preferences for resume. */
    data object BackgroundPaused : SessionEvent
    /** Core requests a fresh viewport during resume. Arm the watchdog before making that call. */
    data object RefreshOnResume : SessionEvent
    data class Connected(
        val width: Int,
        val height: Int,
        val supportsCurtainMode: Boolean,
        val appleRemote: Boolean,
        val fileUpload: Boolean,
        val fileDownload: Boolean,
        val frameUpdateMode: FrameUpdateMode? = null,
        val spiceAudio: Boolean = false,
    ) : SessionEvent
    data class ContinuousUpdates(val mode: FrameUpdateMode) : SessionEvent
    data class SpiceAgent(
        val clipboard: Boolean = false,
        val resize: Boolean = false,
        val upload: Boolean = false,
    ) : SessionEvent
    data class Resized(val width: Int, val height: Int, val canResize: Boolean = false) : SessionEvent

    data class DesktopLayout(
        val width: Int,
        val height: Int,
        val screens: List<DisplayScreen>,
        val canResize: Boolean = false,
    ) : SessionEvent {
        // Use the raw active heads. The crop picker intentionally drops single
        // displays (including a non-primary one) and ambiguous layouts.
        val allowsSpiceResize: Boolean
            get() = screens.singleOrNull()?.let { it.id == 0 && it.width > 0 && it.height > 0 } == true
    }

    /**
     * A completed framebuffer update. [sequence] increases with every update so Compose
     * recomposes even though [bitmap] is reused between frames; treat the pixels as
     * read-only, the session may be drawing the next frame into a different buffer.
     * A null bitmap means the update was submitted directly to the rendering surface.
     */
    data class Frame(
        val sequence: Long,
        val bitmap: Bitmap?,
        val viewport: Viewport,
        val fromRemote: Boolean = true,
    ) : SessionEvent

    /** A null bitmap means the remote server hid its cursor. */
    data class Cursor(val bitmap: Bitmap?, val hotspotX: Int, val hotspotY: Int) : SessionEvent
    data class PointerPosition(val x: Int, val y: Int) : SessionEvent

    /** The region stored in the bitmap, in server pixels. */
    data class Viewport(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
        val scale: Int,
    )

    /** The server asks the client to upload into [path] (Apple drag-in). */
    data class UploadRequest(val handle: Int, val path: String) : SessionEvent

    /** The server offered its pasteboard for a drag-out. */
    data class DragInfo(val handle: Int, val fileUrls: List<String>) : SessionEvent

    data class TransferProgress(
        val handle: Int,
        val ratio: Double?,
        val name: String?,
    ) : SessionEvent

    data class TransferComplete(val handle: Int, val message: String) : SessionEvent

    /** Text copied on the remote machine, to mirror into the local clipboard. */
    data class RemoteClipboard(val text: String) : SessionEvent
    data object ClipboardRequest : SessionEvent

    data class DownloadProgress(
        val handle: Int,
        val name: String?,
        val bytes: Long,
        val total: Long,
    ) : SessionEvent

    data class DownloadComplete(
        val handle: Int,
        val files: Int,
        val directories: Int,
        val bytes: Long,
        val error: String?,
    ) : SessionEvent

    /** A raw Apple transfer container, kept for the download flow. */
    class FileTransfer(
        val handle: Int,
        val subtype: Int,
        val payload: ByteArray,
    ) : SessionEvent

    /** The transport ended; [message] is the localized reason when the remote side closed it. */
    data class Disconnected(val message: String? = null) : SessionEvent
    data class Failed(
        val reason: String,
        val challenge: CredentialChallenge? = null,
        val retryable: Boolean = false,
        val ticketRejected: Boolean = false,
        val hpFallback: Boolean = false,
        val hpReenter: Boolean = false,
    ) : SessionEvent
}

/**
 * The single seam between Compose and the native layer. No screen code depends on
 * how frames are produced, only on [RemoteSession].
 */
object SessionProvider {
    fun create(
        context: Context,
        connection: Connection,
        quality: QualityPreset,
        sshKey: SshKey? = null,
        startInObserveMode: Boolean = connection.startInObserveMode,
        enableVulkan: Boolean = false,
        viewer: uniffi.rfb_ffi.SpiceViewerFile? = null,
    ): RemoteSession = if (connection.isSunshine) {
        require(viewer == null)
        SunshineRemoteSession(context.applicationContext, connection, startInObserveMode)
    } else if (connection.isHp) {
        require(viewer == null)
        HpRemoteSession(context.applicationContext, connection, startInObserveMode)
    } else UniFfiRemoteSession(
        context.applicationContext,
        connection,
        quality,
        sshKey,
        startInObserveMode,
        previews = if (viewer == null) ConnectionStore.shared(context).previews else null,
        viewer = viewer,
        enableVulkan = enableVulkan && NativeVulkanSurface.isAvailable(context),
    )
}
