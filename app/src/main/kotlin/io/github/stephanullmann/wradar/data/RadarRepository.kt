package io.github.stephanullmann.wradar.data

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.time.Duration
import java.time.Instant

/** Ein Messbild für ganz Deutschland als PNG in der Projektion der Karte, mit dem Zeitpunkt der Messung. */
class RadarImage(
    val time: Instant,
    val png: ByteArray,
)

/** Der DWD hat geantwortet, aber ohne brauchbares Bild. Jede andere IOException heißt: keine Antwort. */
class RadarUnavailableException(
    message: String,
) : IOException(message)

/**
 * Die Grenzen des Radarbilds in EPSG:3857, also in Metern der Mercator-Projektion. Sie sind fest, damit der DWD
 * den Kartenausschnitt nicht erfährt.
 */
object RadarBounds {
    const val WEST = 162893.98
    const val SOUTH = 5729950.33
    const val EAST = 2085194.01
    const val NORTH = 7602217.19
}

class RadarRepository(
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    /**
     * Lädt die neueste Messung. Ein Lauf erscheint erst einige Minuten nach seinem Zeitpunkt, deshalb geht die Suche
     * vom jüngsten Zeitpunkt aus in Schritten zurück.
     */
    suspend fun newestMeasurement(now: Instant): RadarImage {
        val stepSeconds = STEP.toSeconds()
        val newest = Instant.ofEpochSecond(now.epochSecond / stepSeconds * stepSeconds)
        for (step in 0 until MAX_REQUESTS) {
            val time = newest - STEP.multipliedBy(step)
            loadPng(time)?.let { return RadarImage(time, it) }
        }
        throw RadarUnavailableException("Keine Messung seit ${newest - STEP.multipliedBy(MAX_REQUESTS - 1L)}")
    }

    /** Liefert null, wenn es zu diesem Zeitpunkt keine Messung gibt. */
    private suspend fun loadPng(time: Instant): ByteArray? =
        try {
            withContext(Dispatchers.IO) {
                val connection = open(measurementUrl(time))
                // Lesen blockiert den Thread und bemerkt einen Abbruch nicht, erst das Trennen beendet es.
                val disconnectAtEnd =
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            awaitCancellation()
                        } finally {
                            connection.disconnect()
                        }
                    }
                try {
                    connection.readPng()
                } finally {
                    disconnectAtEnd.cancel()
                }
            }
        } catch (e: IOException) {
            // Nach einem Abbruch ist die getrennte Verbindung kein Fehler des DWD.
            currentCoroutineContext().ensureActive()
            throw e
        }

    private fun HttpURLConnection.readPng(): ByteArray? {
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = READ_TIMEOUT_MS
        if (responseCode != HttpURLConnection.HTTP_OK) throw RadarUnavailableException("HTTP $responseCode")
        // Eine Warnung heißt: Der Server hat einen anderen Zeitpunkt genommen als den verlangten.
        getHeaderField("Warning")?.let { throw RadarUnavailableException(it) }

        val body = inputStream.use { it.readBytes() }
        if (contentType?.startsWith("image/png") == true) return body
        // Fehler meldet der DWD als XML mit Status 200.
        val error = body.decodeToString()
        if (UNKNOWN_TIME in error) return null
        throw RadarUnavailableException(error)
    }

    private companion object {
        val STEP: Duration = Duration.ofMinutes(5)
        const val MAX_REQUESTS = 6L
        const val CONNECT_TIMEOUT_MS = 15_000

        /** Unter Last braucht der DWD schon einmal über 20 Sekunden für ein Bild. */
        const val READ_TIMEOUT_MS = 45_000
        const val UNKNOWN_TIME = "InvalidDimensionValue"

        /**
         * Eine Messung ist ein Bild, dessen Zeitpunkt gleich dem seines Laufs ist. Ohne beide Angaben liefert der DWD
         * eine Vorhersage. Die Größe entspricht etwa der Auflösung der Daten von 1 km.
         */
        fun measurementUrl(time: Instant): URL =
            URI(
                "https://maps.dwd.de/geoserver/dwd/wms?service=WMS&version=1.3.0&request=GetMap" +
                    "&layers=dwd:Niederschlagsradar&styles=&format=image/png&transparent=true&crs=EPSG:3857" +
                    "&bbox=${RadarBounds.WEST},${RadarBounds.SOUTH},${RadarBounds.EAST},${RadarBounds.NORTH}" +
                    "&width=1200&height=1169&time=$time&dim_reference_time=$time",
            ).toURL()
    }
}
