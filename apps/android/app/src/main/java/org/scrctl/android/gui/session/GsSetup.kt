package org.scrctl.android.gui.session

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.Connection
import org.scrctl.android.gui.data.ConnectionStore
import org.scrctl.android.gui.data.SunshineApp
import org.scrctl.android.gui.data.SunshineApps
import org.scrctl.android.gui.data.SunshineDecoders
import org.scrctl.android.gui.data.sunshineEndpoint
import uniffi.rfb_ffi.GsConfig
import uniffi.rfb_ffi.GsException
import uniffi.rfb_ffi.GsHost
import uniffi.rfb_ffi.GsHostInterface

internal sealed interface GsChoice {
    data object Retry : GsChoice
    data object PairAgain : GsChoice
    data class Start(val id: UInt, val hevc: Boolean) : GsChoice
}

/** Only the encrypted envelope and the user's choice survive a background disconnect. */
internal class GsResumeChoice(
    private val selected: GsChoice.Start,
    private val envelope: ByteArray,
) {
    fun restore(latest: ByteArray?, running: UInt): GsChoice.Start? =
        selected.takeIf { running != 0u && running == it.id && envelope.contentEquals(latest) }
}

internal fun GsChoice.Start.config(
    target: Connection, identity: ByteArray, apps: SunshineApps, hevcAvailable: Boolean, observing: Boolean,
): GsConfig {
    require(identity.isNotEmpty() && apps.selectable(id))
    val profile = target.sunshineProfile
    return GsConfig(
        address = requireNotNull(target.sunshineEndpoint),
        identity = identity.copyOf(),
        appId = id,
        resume = apps.running != 0u,
        width = profile.width.toUInt(),
        height = profile.height.toUInt(),
        fps = profile.fps.toUInt(),
        bitrateKbps = profile.bitrateKbps.toUInt(),
        preferHevc = hevcAvailable && hevc,
        audio = target.sunshineAudio,
        viewOnly = observing,
    )
}

/** This is the only state exposed to Compose. No private keys enter a Bundle or a prompt. */
internal sealed interface GsPrompt {
    class Pin(val digits: String) : GsPrompt
    class Apps(
        val name: String,
        val apps: SunshineApps,
        val hevcAvailable: Boolean,
        val preferHevc: Boolean,
        val choice: CompletableDeferred<GsChoice> = CompletableDeferred(),
    ) : GsPrompt
    class Failed(
        val reason: String,
        val canPairAgain: Boolean,
        val choice: CompletableDeferred<GsChoice> = CompletableDeferred(),
    ) : GsPrompt
}

internal class GsSetup(private val context: Context, private val target: Connection) {
    private val store = ConnectionStore.shared(context)
    private val current = MutableStateFlow<GsPrompt?>(null)
    val prompt = current.asStateFlow()
    private var lastChoice: GsResumeChoice? = null

    suspend fun choose(
        observing: Boolean,
        restoring: Boolean,
        awaitForeground: suspend () -> Unit,
    ): GsConfig = withContext(Dispatchers.Main.immediate) {
        val address = target.sunshineEndpoint ?: error(context.getString(
            if (target.hasInlineTunnel || target.tunnelId != null) R.string.sunshine_direct_only
            else R.string.sunshine_bad_address,
        ))
        check(SunshineDecoders.avc) { context.getString(R.string.sunshine_no_avc) }
        try {
            val preferred = lastChoice.takeIf { restoring }
            lastChoice = null
            chooseApp(address, observing, preferred, awaitForeground)
        } finally {
            current.value = null
        }
    }

    private suspend fun chooseApp(
        address: String,
        observing: Boolean,
        preferred: GsResumeChoice?,
        awaitForeground: suspend () -> Unit,
    ): GsConfig {
        var pairAgain = false
        var resume = preferred
        while (true) {
            currentCoroutineContext().ensureActive()
            awaitForeground()
            current.value = null
            var saved = false
            var secret: ByteArray? = null
            val action = try {
                val previous = withContext(Dispatchers.IO) { store.sunshinePairing(target) }
                saved = previous.envelope != null
                if (resume != null && previous.identity == null && !pairAgain) {
                    failure(context.getString(R.string.sunshine_unauthorized), true)
                } else if (previous.unreadable && !pairAgain) {
                    failure(context.getString(R.string.sunshine_key_error), true)
                } else {
                    val existing = previous.identity.takeUnless { pairAgain }
                    if (pairAgain) previous.identity?.fill(0)
                    val host = withContext(Dispatchers.IO) { GsHost(address) }
                    val catalog = host.use {
                        val identity = existing ?: run {
                            val pin = host.callHost { newPin() }
                            current.value = GsPrompt.Pin(pin)
                            host.callHost { pair(pin) }
                        }
                        secret = identity
                        current.value = null
                        if (existing == null) {
                            check(withContext(Dispatchers.IO) {
                                store.saveSunshinePairing(target, previous, identity)
                            })
                            saved = true
                        }
                        awaitForeground()
                        host.callHost { catalog(identity) }
                    }
                    val apps = SunshineApps(catalog.currentGame, catalog.apps.map { SunshineApp(it.id, it.title) })
                    val hevc = catalog.hevc && SunshineDecoders.hevc(target.sunshineProfile)
                    // Never launch a stopped application or switch to another one automatically.
                    val selected = resume?.restore(previous.envelope, apps.running) ?: run {
                        val picker = GsPrompt.Apps(catalog.name, apps, hevc, hevc && target.sunshineHevc)
                        current.value = picker
                        picker.choice.await()
                    }
                    if (selected is GsChoice.Start) {
                        current.value = null
                        awaitForeground()
                        // Another window could have re-paired or edited the endpoint while the picker was open.
                        val envelope = withContext(Dispatchers.IO) {
                            val latest = store.sunshinePairing(target)
                            try {
                                latest.envelope.takeIf { latest.identity.contentEquals(secret) }
                            } finally {
                                latest.identity?.fill(0)
                            }
                        }
                        if (envelope != null) {
                            lastChoice = GsResumeChoice(selected, envelope)
                            return selected.config(target, checkNotNull(secret), apps, hevc, observing)
                        }
                    }
                    selected
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: GsException.Failed) {
                val reason = when (error.code) {
                    "invalid_address" -> R.string.sunshine_bad_address
                    "host_identity", "tls" -> R.string.sunshine_host_identity
                    "unauthorized", "invalid_credentials" -> R.string.sunshine_unauthorized
                    "invalid_pin", "pairing_rejected", "invalid_host_proof" -> R.string.sunshine_pin_rejected
                    "timeout", "connection" -> R.string.sunshine_unreachable
                    else -> null
                }
                failure(reason?.let { context.getString(it) } ?: error.reason, saved)
            } catch (_: Exception) {
                failure(context.getString(R.string.sunshine_key_error), saved)
            } finally {
                secret?.fill(0)
            }
            resume = null
            pairAgain = action == GsChoice.PairAgain
        }
    }

    private suspend fun failure(reason: String, canPairAgain: Boolean): GsChoice {
        val failed = GsPrompt.Failed(reason, canPairAgain)
        current.value = failed
        return failed.choice.await()
    }
}

/** Cancel the native request immediately, before waiting for the blocking IO child to return. */
internal suspend fun <T> GsHostInterface.callHost(operation: GsHostInterface.() -> T): T = supervisorScope {
    val task = async(Dispatchers.IO) { operation() }
    try {
        task.await()
    } catch (cancelled: CancellationException) {
        this@callHost.cancel()
        throw cancelled
    }
}
