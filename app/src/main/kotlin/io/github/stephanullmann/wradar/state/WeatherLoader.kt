package io.github.stephanullmann.wradar.state

import io.github.stephanullmann.wradar.data.Connection
import io.github.stephanullmann.wradar.data.Forecast
import io.github.stephanullmann.wradar.data.Marker
import io.github.stephanullmann.wradar.data.Position
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.io.IOException

/** Entscheidet, wann welche Vorhersage vom DWD kommt, und schreibt das Ergebnis in [state]. */
class WeatherLoader(
    private val state: MutableStateFlow<WeatherState>,
    private val nearestPlace: suspend (Position) -> String?,
    private val loadForecast: suspend (placeId: String) -> Forecast,
    private val elapsedMillis: () -> Long,
) {
    private val forecasts = mutableMapOf<String, Forecast>()

    /** Vorher fragt die App nicht wieder nach diesem Ort, egal wie oft jemand die Markierung antippt. */
    private val nextLoad = mutableMapOf<String, Long>()

    /** Läuft, solange die App sichtbar ist. Eine neue Auswahl oder ein neues Netz stößt das Laden wieder an. */
    suspend fun keepLoaded(
        selected: Flow<Marker?>,
        connection: Flow<Connection>,
    ) {
        val places = selected.distinctUntilChangedBy { it?.id }.map { it?.id to it?.let { nearestPlace(it.position) } }
        combine(places, connection) { (markerId, placeId), connection ->
            show(markerId, placeId)
            placeId to (connection != Connection.NONE)
        }
            // Zwei Markierungen mit demselben Ort teilen sich einen laufenden Download, ebenso ein Wechsel zwischen WLAN und Mobilfunk.
            .distinctUntilChanged()
            .collectLatest { (placeId, online) ->
                if (placeId != null && online) {
                    load(placeId)
                } else {
                    state.update { it.copy(loading = false) }
                }
            }
    }

    private fun show(
        markerId: String?,
        placeId: String?,
    ) = state.update {
        if (placeId == it.placeId) {
            it.copy(markerId = markerId)
        } else {
            it.copy(markerId = markerId, placeId = placeId, forecast = forecasts[placeId], loading = true)
        }
    }

    /**
     * Lädt sofort und dann stündlich. Nach einem Fehler folgt ein einziger früher Versuch, denn oft meldet Android ein
     * Netz schon, bevor es trägt.
     */
    private suspend fun load(placeId: String) {
        var retrySoon = true
        var pause = (nextLoad[placeId] ?: 0) - elapsedMillis()
        while (true) {
            if (pause > 0) {
                state.update { if (it.placeId == placeId) it.copy(loading = false) else it }
                delay(pause)
            }
            state.update { if (it.placeId == placeId) it.copy(loading = true) else it }
            try {
                val forecast = loadForecast(placeId)
                forecasts[placeId] = forecast
                state.update { if (it.placeId == placeId) it.copy(forecast = forecast) else it }
                nextLoad[placeId] = elapsedMillis() + LOAD_INTERVAL_MS
                pause = LOAD_INTERVAL_MS
                retrySoon = true
            } catch (_: IOException) {
                nextLoad[placeId] = elapsedMillis() + RETRY_MS
                pause = if (retrySoon) RETRY_MS else LOAD_INTERVAL_MS
                retrySoon = false
            }
        }
    }

    private companion object {
        const val LOAD_INTERVAL_MS = 3_600_000L
        const val RETRY_MS = 60_000L
    }
}
