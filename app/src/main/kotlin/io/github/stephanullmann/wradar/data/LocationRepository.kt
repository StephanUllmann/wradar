package io.github.stephanullmann.wradar.data

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.LocationListener
import android.location.LocationManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

data class Position(
    val latitude: Double,
    val longitude: Double,
)

fun Context.hasLocationPermission(): Boolean = checkSelfPermission(ACCESS_COARSE_LOCATION) == PERMISSION_GRANTED

class LocationRepository(
    private val context: Context,
) {
    /** Erst die letzte bekannte Position, dann jede neue. Ohne Berechtigung endet der Flow sofort. */
    fun positions(): Flow<Position> =
        callbackFlow {
            if (context.checkSelfPermission(ACCESS_COARSE_LOCATION) != PERMISSION_GRANTED) {
                close()
                return@callbackFlow
            }
            val locationManager = context.getSystemService(LocationManager::class.java)
            val listener = LocationListener { trySend(Position(it.latitude, it.longitude)) }
            locationManager
                .getLastKnownLocation(LocationManager.FUSED_PROVIDER)
                ?.let(listener::onLocationChanged)
            locationManager.requestLocationUpdates(
                LocationManager.FUSED_PROVIDER,
                UPDATE_INTERVAL_MS,
                0f,
                context.mainExecutor,
                listener,
            )
            awaitClose { locationManager.removeUpdates(listener) }
        }

    private companion object {
        // Öfter liefert Android Apps mit nur ungefährem Standort ohnehin keine neue Position.
        const val UPDATE_INTERVAL_MS = 10 * 60_000L
    }
}
