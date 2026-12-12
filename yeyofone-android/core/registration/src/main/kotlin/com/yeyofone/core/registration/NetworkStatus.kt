package com.yeyofone.core.registration

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow

fun interface NetworkStatus {
    fun online(): Flow<Boolean>

    /**
     * Emits each time the device is on a different network than before: a switch between Wi-Fi
     * and cellular, an address change, or a return after the network was lost. Not on subscription.
     */
    fun changes(): Flow<Unit> = emptyFlow()
}

/**
 * Turns successive default-network identities (null while offline) into change notifications:
 * the first network seen is the baseline; after that any different identity, including the same
 * network returning after a loss, is a change.
 */
fun networkChanges(identities: Flow<String?>): Flow<Unit> = kotlinx.coroutines.flow.flow {
    var baseline: String? = null
    var seen = false
    var lostSinceBaseline = false
    identities.collect { identity ->
        when {
            identity == null -> if (seen) lostSinceBaseline = true
            !seen -> { seen = true; baseline = identity }
            identity != baseline || lostSinceBaseline -> {
                baseline = identity
                lostSinceBaseline = false
                emit(Unit)
            }
        }
    }
}

class AndroidNetworkStatus(context: Context) : NetworkStatus {
    private val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)

    override fun online(): Flow<Boolean> = callbackFlow {
        fun current() = manager.activeNetwork?.let(manager::getNetworkCapabilities)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        trySend(current())
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(current()) }
            override fun onLost(network: Network) { trySend(current()) }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { trySend(current()) }
        }
        manager.registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), callback)
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()

    override fun changes(): Flow<Unit> = networkChanges(defaultNetworkIdentity())

    /** The default network and its addresses, or null while there is none. */
    private fun defaultNetworkIdentity(): Flow<String?> = callbackFlow {
        fun identity(network: Network?, properties: LinkProperties?): String? {
            network ?: return null
            val addresses = (properties ?: manager.getLinkProperties(network))?.linkAddresses
                ?.map { it.address.hostAddress }?.sorted().orEmpty()
            return "$network|${addresses.joinToString(",")}"
        }
        trySend(identity(manager.activeNetwork, null))
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(identity(network, null)) }
            override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) { trySend(identity(network, properties)) }
            override fun onLost(network: Network) { trySend(identity(manager.activeNetwork?.takeIf { it != network }, null)) }
        }
        manager.registerDefaultNetworkCallback(callback)
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()
}
