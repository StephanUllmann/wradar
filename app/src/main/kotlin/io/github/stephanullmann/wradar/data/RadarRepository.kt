package io.github.stephanullmann.wradar.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.time.Instant

/**
 * Die neueste Messung für ganz Deutschland als PNG in der Projektion der Karte. [run] ist ihr Zeitpunkt, [serverTime]
 * die Uhrzeit des DWD bei der Ankunft. Ohne [png] ist es immer noch die Messung, die der Aufrufer schon kennt.
 */
class NewestMeasurement(
    val run: Instant,
    val serverTime: Instant,
    val png: ByteArray?,
)

/**
 * Der DWD hat geantwortet, aber ohne brauchbares Bild. Eine [SocketTimeoutException] heißt: verbunden, aber der Server
 * ist zu langsam. Jede andere IOException heißt: keine Antwort.
 */
open class RadarUnavailableException(
    message: String,
) : IOException(message)

/** Nur dieses eine Bild fehlt beim DWD, sonst antwortet er normal. */
class RadarImageMissingException(
    frame: RadarFrame,
) : RadarUnavailableException("Kein Bild für $frame")

/**
 * Die Grenzen des Radarbilds in EPSG:3857, also in Metern der Mercator-Projektion. Sie sind fest, damit der DWD
 * den Kartenausschnitt nicht erfährt. Breite und Höhe sind die Bildpunkte dieser Fläche, einer ist rund 1 km groß.
 */
object RadarBounds {
    const val WEST = 162893.98
    const val SOUTH = 5729950.33
    const val EAST = 2085194.01
    const val NORTH = 7602217.19
    const val WIDTH = 1200
    const val HEIGHT = 1169
}

class RadarRepository(
    private val nanoTime: () -> Long = System::nanoTime,
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    /**
     * Lädt die neueste Messung. Ein Lauf erscheint erst einige Minuten nach seinem Zeitpunkt, deshalb geht die Suche
     * vom jüngsten Zeitpunkt aus in Schritten zurück. Den jüngsten Zeitpunkt bestimmt die Uhr des DWD: Geht die des
     * Geräts nach, bekäme die App sonst ohne jede Warnung ein altes Bild. [deviceTime] ist nur die erste Vermutung.
     * Kommt die Suche bei [known] an, gibt es nichts Neueres, und diese Messung wird kein zweites Mal geladen.
     */
    suspend fun newestMeasurement(
        deviceTime: Instant,
        known: Instant? = null,
    ): NewestMeasurement {
        var newest = lastFullStep(deviceTime)
        var time = newest
        repeat(MAX_REQUESTS) {
            val answer = request(RadarFrame(time, run = time), newest, deviceTime)
            val newestAtServer = lastFullStep(answer.serverTime)
            if (newestAtServer != newest) {
                newest = newestAtServer
                time = newest
            } else if (answer.png != null) {
                return NewestMeasurement(time, answer.arrivedAt, answer.png)
            } else {
                time -= RADAR_STEP
            }
            if (time == known) return NewestMeasurement(time, answer.arrivedAt, png = null)
        }
        throw RadarUnavailableException("Keine Messung nach $time")
    }

    /**
     * Ist der Zeitpunkt einer Vorhersage erreicht, liefert der DWD an ihrer Stelle ohne jede Warnung die letzte
     * Messung. Deshalb zählt eine Vorhersage nur, wenn ihr Zeitpunkt bei der Ankunft noch bevorsteht.
     */
    suspend fun image(
        frame: RadarFrame,
        deviceTime: Instant = Instant.now(),
    ): ByteArray {
        val answer = request(frame, newest = null, deviceTime)
        val replaced = frame.isForecast && frame.time <= answer.arrivedAt
        return answer.png?.takeUnless { replaced } ?: throw RadarImageMissingException(frame)
    }

    /**
     * Ohne [png] gibt es zu diesem Zeitpunkt keine Messung, oder es wurde nach dem falschen Zeitpunkt gesucht.
     * [serverTime] ist der Beginn der Anfrage auf der Uhr des DWD, [arrivedAt] das Ende der Antwort, denn dazwischen
     * können viele Sekunden liegen.
     */
    private class Answer(
        val serverTime: Instant,
        val arrivedAt: Instant,
        val png: ByteArray?,
    )

    private suspend fun request(
        frame: RadarFrame,
        newest: Instant?,
        deviceTime: Instant,
    ): Answer = request({ open(urlOf(frame)) }) { readAnswer(newest, deviceTime) }

    private fun HttpURLConnection.readAnswer(
        newest: Instant?,
        deviceTime: Instant,
    ): Answer {
        val begin = nanoTime()
        connectInTime()
        if (responseCode != HttpURLConnection.HTTP_OK) throw RadarUnavailableException("HTTP $responseCode")
        // Eine Warnung heißt: Der Server hat einen anderen Zeitpunkt genommen als den verlangten.
        getHeaderField("Warning")?.let { throw RadarUnavailableException(it) }

        // Ohne den Header „Date“ liefert HttpURLConnection 0.
        val serverTime = if (date > 0) Instant.ofEpochMilli(date) else deviceTime

        fun answer(png: ByteArray?) = Answer(serverTime, serverTime.plusNanos(nanoTime() - begin), png)
        if (newest != null && lastFullStep(serverTime) != newest) return answer(null)

        val body = inputStream.use { it.readBytes() }
        if (contentType?.startsWith("image/png") == true) return answer(body)
        // Fehler meldet der DWD als XML mit Status 200.
        val error = body.decodeToString()
        if (UNKNOWN_TIME in error) return answer(null)
        throw RadarUnavailableException(error)
    }

    private companion object {
        const val MAX_REQUESTS = 6
        const val UNKNOWN_TIME = "InvalidDimensionValue"

        fun lastFullStep(time: Instant): Instant = Instant.ofEpochSecond(time.epochSecond / RADAR_STEP.seconds * RADAR_STEP.seconds)

        /**
         * Der Zeitpunkt des Laufs gehört immer dazu. Fehlt er oder ist er ein anderer, liefert der DWD ohne Fehler ein
         * anderes Bild. Die Größe entspricht etwa der Auflösung der Daten von 1 km, png8 halbiert die Datenmenge.
         */
        fun urlOf(frame: RadarFrame): URL =
            URI(
                "https://maps.dwd.de/geoserver/dwd/wms?service=WMS&version=1.3.0&request=GetMap" +
                    "&layers=dwd:Niederschlagsradar&styles=&format=image/png8&transparent=true&crs=EPSG:3857" +
                    "&bbox=${RadarBounds.WEST},${RadarBounds.SOUTH},${RadarBounds.EAST},${RadarBounds.NORTH}" +
                    "&width=${RadarBounds.WIDTH}&height=${RadarBounds.HEIGHT}&time=${frame.time}&dim_reference_time=${frame.run}",
            ).toURL()
    }
}
