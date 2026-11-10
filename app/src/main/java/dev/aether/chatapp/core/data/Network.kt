package dev.aether.chatapp.core.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** What the phone is connected to, as far as downloads care. */
enum class NetworkKind { NONE, METERED, UNMETERED }

/** The default network's kind, now and whenever it changes. */
fun networkKind(context: Context): Flow<NetworkKind> = callbackFlow {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    // The default-network callback reports the new network's capabilities
    // after it is available, and onLost when there is none left.
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            trySend(kindOf(caps))
        }

        override fun onLost(network: Network) {
            trySend(NetworkKind.NONE)
        }
    }
    trySend(manager.activeNetwork?.let(manager::getNetworkCapabilities)?.let(::kindOf) ?: NetworkKind.NONE)
    manager.registerDefaultNetworkCallback(callback)
    awaitClose { manager.unregisterNetworkCallback(callback) }
}.distinctUntilChanged()

private fun kindOf(caps: NetworkCapabilities): NetworkKind = when {
    !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> NetworkKind.NONE
    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) -> NetworkKind.UNMETERED
    else -> NetworkKind.METERED
}
