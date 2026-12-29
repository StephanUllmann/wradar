package io.github.stephanullmann.wradar.data

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.time.Duration
import java.time.Instant

/**
 * Ein Messbild für ganz Deutschland als PNG in der Projektion der Karte. [time] ist der Zeitpunkt der Messung,
 * [age] ihr Alter bei der Ankunft nach der Uhr des DWD.
 */
class RadarImage(
    val time: Instant,
    val age: Duration,
    val png: ByteArray,
)

/**
 * Der DWD hat geantwortet, aber ohne brauchbares Bild. Eine [SocketTimeoutException] heißt: verbunden, aber der Server
 * ist zu langsam. Jede andere IOException heißt: keine Antwort.
 */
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
     * vom jüngsten Zeitpunkt aus in Schritten zurück. Den jüngsten Zeitpunkt bestimmt die Uhr des DWD: Geht die des
     * Geräts nach, bekäme die App sonst ohne jede Warnung ein altes Bild. [deviceTime] ist nur die erste Vermutung.
     */
    suspend fun newestMeasurement(deviceTime: Instant = Instant.now()): RadarImage {
        var newest = lastFullStep(deviceTime)
        var time = newest
        repeat(MAX_REQUESTS) {
            val answer = request(time, newest, deviceTime)
            val newestAtServer = lastFullStep(answer.serverTime)
            if (newestAtServer != newest) {
                newest = newestAtServer
                time = newest
            } else if (answer.png != null) {
                return RadarImage(time, Duration.between(time, answer.serverTime), answer.png)
            } else {
                time -= STEP
            }
        }
        throw RadarUnavailableException("Keine Messung nach $time")
    }

    /** Ohne [png] gibt es zu diesem Zeitpunkt keine Messung, oder es wurde nach dem falschen Zeitpunkt gesucht. */
    private class Answer(
        val serverTime: Instant,
        val png: ByteArray?,
    )

    private suspend fun request(
        time: Instant,
        newest: Instant,
        deviceTime: Instant,
    ): Answer =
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
                    ensureActive()
                    connection.readAnswer(newest, deviceTime)
                } finally {
                    disconnectAtEnd.cancel()
                }
            }
        } catch (e: IOException) {
            // Nach einem Abbruch ist die getrennte Verbindung kein Fehler des DWD.
            currentCoroutineContext().ensureActive()
            throw e
        }

    private fun HttpURLConnection.readAnswer(
        newest: Instant,
        deviceTime: Instant,
    ): Answer {
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = READ_TIMEOUT_MS
        try {
            connect()
        } catch (e: SocketTimeoutException) {
            // Ab hier heißt eine SocketTimeoutException nur noch: verbunden, aber der Server ist zu langsam.
            throw ConnectException(e.message)
        }
        if (responseCode != HttpURLConnection.HTTP_OK) throw RadarUnavailableException("HTTP $responseCode")
        // Eine Warnung heißt: Der Server hat einen anderen Zeitpunkt genommen als den verlangten.
        getHeaderField("Warning")?.let { throw RadarUnavailableException(it) }

        // Ohne den Header „Date“ liefert HttpURLConnection 0.
        val serverTime = if (date > 0) Instant.ofEpochMilli(date) else deviceTime
        if (lastFullStep(serverTime) != newest) return Answer(serverTime, null)

        val body = inputStream.use { it.readBytes() }
        if (contentType?.startsWith("image/png") == true) return Answer(serverTime, body)
        // Fehler meldet der DWD als XML mit Status 200.
        val error = body.decodeToString()
        if (UNKNOWN_TIME in error) return Answer(serverTime, null)
        throw RadarUnavailableException(error)
    }

    private companion object {
        val STEP: Duration = Duration.ofMinutes(5)
        const val MAX_REQUESTS = 6
        const val CONNECT_TIMEOUT_MS = 15_000

        /** Unter Last braucht der DWD schon einmal über 20 Sekunden für ein Bild. */
        const val READ_TIMEOUT_MS = 45_000
        const val UNKNOWN_TIME = "InvalidDimensionValue"

        fun lastFullStep(time: Instant): Instant = Instant.ofEpochSecond(time.epochSecond / STEP.toSeconds() * STEP.toSeconds())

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
