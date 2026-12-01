package org.scrctl.android.gui.ui.session

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.Network
import android.net.RouteInfo
import android.util.Log
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow

internal data class SessionNetworkPath(
    val network: Network?,
    val interfaceName: String?,
    val addresses: Set<LinkAddress>,
    val routes: Set<RouteInfo>,
) {
    val available: Boolean get() = network != null
}

internal fun sessionNetworkPaths(context: Context) = callbackFlow {
    val manager = checkNotNull(context.getSystemService(ConnectivityManager::class.java))
    fun publish(network: Network?, links: LinkProperties?) {
        trySend(
            SessionNetworkPath(
                network,
                links?.interfaceName,
                links?.linkAddresses.orEmpty().toSet(),
                links?.routes.orEmpty().toSet(),
            ),
        )
    }

    val callback = object : ConnectivityManager.NetworkCallback() {
        private var current = manager.activeNetwork

        override fun onAvailable(network: Network) {
            // API 26+ delivers link properties immediately after this callback.
            current = network
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            if (network == current) publish(network, linkProperties)
        }

        override fun onLost(network: Network) {
            if (network == current) {
                current = null
                publish(null, null)
            }
        }
    }

    try {
        val initial = manager.activeNetwork
        publish(initial, initial?.let(manager::getLinkProperties))
        manager.registerDefaultNetworkCallback(callback)
    } catch (error: SecurityException) {
        Log.d("SessionNetworkPath", "Default network observation unavailable", error)
        close()
        return@callbackFlow
    }
    awaitClose { manager.unregisterNetworkCallback(callback) }
}
