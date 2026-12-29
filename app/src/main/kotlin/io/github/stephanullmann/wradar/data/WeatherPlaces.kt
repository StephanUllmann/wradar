package io.github.stephanullmann.wradar.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Die Orte, für die der DWD eine Vorhersage veröffentlicht. Die Liste liegt in der App, denn die Suche nach dem
 * nächsten verriete einem Server die Position der Markierung. Sie kommt aus `tools/build_weather_places.py`.
 */
class WeatherPlaces(
    private val open: () -> InputStream,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private class Place(
        val id: String,
        val position: Position,
    )

    private val places by lazy {
        open().bufferedReader().useLines { lines ->
            lines
                .map { line ->
                    val (id, latitude, longitude) = line.split(" ")
                    Place(id, Position(latitude.toDouble(), longitude.toDouble()))
                }.toList()
        }
    }

    /** Die Kennung des nächsten Ortes oder null, wenn auch er zu weit weg ist. */
    suspend fun nearest(position: Position): String? =
        withContext(dispatcher) {
            places
                .map { it.id to distanceKm(it.position, position) }
                .minBy { (_, distance) -> distance }
                .takeIf { (_, distance) -> distance <= MAX_DISTANCE_KM }
                ?.first
        }

    private companion object {
        const val MAX_DISTANCE_KM = 50.0
    }
}

/** Auf der Erdkugel gerechnet. Ein Längengrad ist in Deutschland nur gut halb so lang wie ein Breitengrad. */
internal fun distanceKm(
    one: Position,
    other: Position,
): Double {
    val north = Math.toRadians(other.latitude - one.latitude)
    val east = Math.toRadians(other.longitude - one.longitude)
    val shrink = cos(Math.toRadians(one.latitude)) * cos(Math.toRadians(other.latitude))
    return 2 * 6371 * asin(sqrt(sin(north / 2).pow(2) + shrink * sin(east / 2).pow(2)).coerceAtMost(1.0))
}
