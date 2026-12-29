package io.github.stephanullmann.wradar.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Ob das Netz nach Volumen abgerechnet wird, meldet Android. Im Mobilfunk ist das der Normalfall. */
enum class Connection { NONE, METERED, UNMETERED }

class NetworkRepository(
    private val context: Context,
) {
    val connection: Flow<Connection> =
        callbackFlow {
            val connectivityManager = context.getSystemService(ConnectivityManager::class.java)
            val callback =
                object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(
                        network: Network,
                        networkCapabilities: NetworkCapabilities,
                    ) {
                        trySend(networkCapabilities.toConnection())
                    }

                    override fun onLost(network: Network) {
                        trySend(Connection.NONE)
                    }
                }
            // Ohne Netz meldet sich der Callback nach dem Registrieren nicht, deshalb der Startwert von Hand.
            val current = connectivityManager.getNetworkCapabilities(connectivityManager.activeNetwork)
            trySend(current?.toConnection() ?: Connection.NONE)
            connectivityManager.registerDefaultNetworkCallback(callback)
            awaitClose { connectivityManager.unregisterNetworkCallback(callback) }
        }.distinctUntilChanged()

    private fun NetworkCapabilities.toConnection() =
        if (hasCapability(NET_CAPABILITY_NOT_METERED)) Connection.UNMETERED else Connection.METERED
}
