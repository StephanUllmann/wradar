package io.github.stephanullmann.wradar.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED
import android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED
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
        observe {
            when {
                it == null -> Connection.NONE
                it.hasCapability(NET_CAPABILITY_NOT_METERED) -> Connection.UNMETERED
                else -> Connection.METERED
            }
        }

    /** Ob Android das Internet wirklich erreicht hat. In einem WLAN mit Anmeldeseite ist das nicht der Fall. */
    val validated: Flow<Boolean> = observe { it != null && it.hasCapability(NET_CAPABILITY_VALIDATED) }

    /** [read] bekommt null, wenn es kein Netz gibt. */
    private fun <T> observe(read: (NetworkCapabilities?) -> T): Flow<T> =
        callbackFlow {
            val connectivityManager = context.getSystemService(ConnectivityManager::class.java)
            val callback =
                object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(
                        network: Network,
                        networkCapabilities: NetworkCapabilities,
                    ) {
                        trySend(read(networkCapabilities))
                    }

                    override fun onLost(network: Network) {
                        trySend(read(null))
                    }
                }
            // Ohne Netz meldet sich der Callback nach dem Registrieren nicht, deshalb der Startwert von Hand.
            trySend(read(connectivityManager.getNetworkCapabilities(connectivityManager.activeNetwork)))
            connectivityManager.registerDefaultNetworkCallback(callback)
            awaitClose { connectivityManager.unregisterNetworkCallback(callback) }
        }.distinctUntilChanged()
}
