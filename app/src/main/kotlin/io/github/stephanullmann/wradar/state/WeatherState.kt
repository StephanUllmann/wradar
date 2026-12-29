package io.github.stephanullmann.wradar.state

import io.github.stephanullmann.wradar.data.Forecast
import io.github.stephanullmann.wradar.data.Marker
import java.time.Duration
import java.time.Instant

/** Die Vorhersage für die ausgewählte Markierung. Sie liegt nur im Speicher, denn der Ort verrät die Gegend. */
data class WeatherState(
    /** Zu dieser Markierung gehört alles Übrige. */
    val markerId: String? = null,
    /** Der nächste Vorhersageort oder null, wenn es in der Nähe keinen gibt. */
    val placeId: String? = null,
    val forecast: Forecast? = null,
    val loading: Boolean = false,
    /** Die Uhr des Geräts. Sie zählt nur, solange die Uhrzeit des DWD nicht bekannt ist. */
    val deviceTime: Instant = Instant.now(),
) {
    /**
     * Das Wetter zur Uhrzeit am Regler. Verlangt die Oberfläche es schon für eine neue Markierung, während hier noch
     * die vorige steht, gibt es lieber keines als das falsche.
     */
    fun shownFor(
        marker: Marker,
        radar: RadarState,
    ): MarkerWeather {
        if (marker.id != markerId) return MarkerWeather.Loading
        if (placeId == null) return MarkerWeather.NoPlace
        val now = radar.now ?: deviceTime
        val time = radar.position?.time ?: now
        val hour = forecast?.takeIf { now <= it.run + MAX_AGE }?.hourAt(time)
        val celsius = hour?.celsius ?: return if (loading) MarkerWeather.Loading else MarkerWeather.Unavailable
        return MarkerWeather.Values(celsius, hour.code, hour.cloudCover, isDay(marker.position, time))
    }

    private companion object {
        val MAX_AGE: Duration = Duration.ofHours(24)
    }
}

/** Was im Feld der Markierung steht. */
sealed interface MarkerWeather {
    data object Loading : MarkerWeather

    data object Unavailable : MarkerWeather

    data object NoPlace : MarkerWeather

    data class Values(
        val celsius: Int,
        val code: Int?,
        val cloudCover: Double?,
        val day: Boolean,
    ) : MarkerWeather
}
