package io.github.stephanullmann.wradar.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.zip.ZipInputStream

/** Lädt die Punktvorhersage MOSMIX_L des DWD. */
class WeatherRepository(
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    /**
     * Der DWD erfährt nur [placeId], nie die Position der Markierung. Auch die Kennung verrät die Gegend und gehört
     * deshalb in keine Fehlermeldung.
     */
    suspend fun forecast(placeId: String): Forecast =
        request({ open(urlOf(placeId)) }) {
            connectInTime()
            if (responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP $responseCode")
            ZipInputStream(inputStream).use(::readForecast)
        }

    private fun urlOf(placeId: String): URL =
        URI(
            "https://opendata.dwd.de/weather/local_forecasts/mos/MOSMIX_L/single_stations/$placeId/kml/MOSMIX_L_LATEST_$placeId.kmz",
        ).toURL()
}
