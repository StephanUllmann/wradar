package io.github.stephanullmann.wradar.state

import io.github.stephanullmann.wradar.data.Connection
import io.github.stephanullmann.wradar.data.NewestMeasurement
import io.github.stephanullmann.wradar.data.RadarArrival
import io.github.stephanullmann.wradar.data.RadarCache
import io.github.stephanullmann.wradar.data.RadarFrame
import io.github.stephanullmann.wradar.data.RadarImageMissingException
import io.github.stephanullmann.wradar.data.RadarUnavailableException
import io.github.stephanullmann.wradar.data.radarRange
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.Duration
import java.time.Instant

/** Entscheidet, wann welches Bild vom DWD kommt, und schreibt das Ergebnis in [state]. */
class RadarLoader(
    private val state: MutableStateFlow<RadarState>,
    private val loadNewest: suspend (now: Instant, known: Instant?) -> NewestMeasurement,
    private val loadImage: suspend (RadarFrame) -> ByteArray,
    private val cache: RadarCache,
    private val elapsedMillis: () -> Long,
) {
    private var nextRefresh = 0L
    private var imagesPausedUntil = 0L
    private val refreshRetries = Retries()
    private val imageRetries = Retries()
    private var missingRetriedFor: Instant? = null
    private val replaced = mutableSetOf<RadarFrame>()

    /** Läuft, solange die App sichtbar ist. Danach gilt der Regler wieder als unbenutzt. */
    suspend fun keepLoaded(connection: Flow<Connection>) {
        restore()
        try {
            connection.distinctUntilChanged().collectLatest {
                if (it != Connection.NONE) load(metered = it == Connection.METERED)
            }
        } finally {
            state.update { it.copy(used = false) }
        }
    }

    /** Beim ersten Mal kennt die App nur die Dateien. Später kann Android sie im Hintergrund gelöscht haben. */
    private suspend fun restore() {
        val saved = cache.restore()
        if (saved != null && state.value.arrival == null) {
            nextRefresh = saved.arrival.elapsedMillis?.plus(REFRESH_INTERVAL.toMillis()) ?: 0
            state.update { it.copy(arrival = saved.arrival, now = saved.arrival.timeAt(elapsedMillis())) }
        }
        state.update { it.copy(available = saved?.frames.orEmpty() intersect it.frames.toSet()) }
    }

    private suspend fun load(metered: Boolean) {
        try {
            while (true) {
                val now = elapsedMillis()
                state.update { it.copy(now = it.arrival?.timeAt(now)) }
                val missing = state.value.missing(metered)
                val imagesDue = if (missing.isEmpty()) Long.MAX_VALUE else imagesPausedUntil
                val loading = now >= minOf(nextRefresh, imagesDue)
                state.update { it.copy(loading = loading) }
                if (now >= nextRefresh) {
                    refresh()
                } else if (loading) {
                    loadMissing(metered)
                } else {
                    // Früher geht es weiter, wenn der Nutzer den Regler benutzt oder eine Datei verschwunden ist.
                    withTimeoutOrNull(minOf(nextRefresh, imagesDue) - now) {
                        state.first { it.missing(metered) != missing }
                    }
                }
            }
        } finally {
            state.update { it.copy(loading = false) }
        }
    }

    private suspend fun refresh() {
        val arrival = state.value.arrival
        val known = arrival?.run?.takeIf { RadarFrame(it, it) in state.value.available }
        val pause =
            try {
                onNewest(loadNewest(arrival?.timeAt(elapsedMillis()) ?: Instant.now(), known))
                refreshRetries.reset()
                REFRESH_INTERVAL
            } catch (e: IOException) {
                state.update { it.copy(refreshFailed = true) }
                refreshRetries.pauseAfter(e)
            }
        nextRefresh = elapsedMillis() + pause.toMillis()
        // Einem DWD, der gerade nicht antwortet, schickt die App auch keine anderen Anfragen.
        if (state.value.refreshFailed) imagesPausedUntil = maxOf(imagesPausedUntil, nextRefresh)
    }

    private suspend fun onNewest(newest: NewestMeasurement) {
        val frame = RadarFrame(newest.run, newest.run)
        val arrival = RadarArrival(newest.run, newest.serverTime, elapsedMillis())
        // shortcut: ein voller Speicher sieht aus wie ein Fehler des DWD, eigene Meldung, falls das je vorkommt.
        newest.png?.let { cache.save(frame, it) }
        cache.save(arrival)
        val range = radarRange(newest.run).toSet()
        state.update { old ->
            old.copy(
                arrival = arrival,
                now = newest.serverTime,
                available = (old.available + frame) intersect range,
                failed = old.failed intersect range,
                refreshFailed = false,
            )
        }
        cache.keepOnly(newest.run)
    }

    /**
     * Lädt die fehlenden Bilder, bis alle da sind, die nächste Messung fällig ist oder der DWD versagt. Dann beginnt
     * kein Bild mehr. So bekommt ein überlasteter Server höchstens [PARALLEL_LOADS] Anfragen und dann Ruhe.
     */
    private suspend fun loadMissing(metered: Boolean) {
        val asked = mutableSetOf<RadarFrame>()
        var missingAtServer = 0
        var failure: IOException? = null
        var completed = false
        try {
            coroutineScope {
                repeat(PARALLEL_LOADS) {
                    launch {
                        while (failure == null && missingAtServer < MAX_MISSING && elapsedMillis() < nextRefresh) {
                            val frame = state.value.nextToLoad(metered, asked) ?: break
                            asked += frame
                            try {
                                cache.save(frame, loadImage(frame))
                                state.update { it.copy(available = it.available + frame, failed = it.failed - frame) }
                            } catch (e: IOException) {
                                if (e is RadarImageMissingException) missingAtServer++ else failure = e
                                state.update { it.copy(failed = it.failed + frame) }
                            }
                        }
                    }
                }
            }
            completed = true
        } finally {
            // Auch bei Abbruch (Netzwechsel oder Hintergrund) darf ein bereits gescheiterter DWD seine Pause behalten.
            val serverFailure = failure
            if (serverFailure != null) {
                imagesPausedUntil = elapsedMillis() + imageRetries.pauseAfter(serverFailure).toMillis()
            } else {
                if (completed) imageRetries.reset()
                if (missingAtServer > 0) imagesPausedUntil = nextTryForMissing()
            }
        }
    }

    /**
     * Der DWD veröffentlicht einen Lauf nicht auf einen Schlag, die letzten Vorhersagen kommen einige Sekunden später.
     * Deshalb lohnt sich je Lauf ein früher Versuch, danach erst wieder nach der nächsten Messung.
     */
    private fun nextTryForMissing(): Long {
        val run = state.value.arrival?.run
        if (missingRetriedFor == run) return nextRefresh
        missingRetriedFor = run
        return minOf(nextRefresh, elapsedMillis() + RETRY_INTERVAL.toMillis())
    }

    suspend fun read(frame: RadarFrame): ByteArray? {
        val png = cache.read(frame)
        if (png == null) onUnreadable(frame)
        return png
    }

    /** Eine fehlende oder beschädigte Datei wird sofort ersetzt. Taugt auch der Ersatz nichts, folgt eine Pause. */
    suspend fun onUnreadable(frame: RadarFrame) {
        // Beim Wechsel des Laufs verschwinden Dateien mit Absicht.
        if (frame !in state.value.available) return
        val before = state.value
        cache.delete(frame)
        // Fehlt eine Datei, hat Android meist den ganzen Ordner geleert.
        val gone = before.available - cache.frames(checkNotNull(before.arrival).run)
        val giveUp = !replaced.add(frame)
        if (giveUp) imagesPausedUntil = elapsedMillis() + REFRESH_INTERVAL.toMillis()
        state.update {
            it.copy(available = it.available - gone, failed = if (giveUp) it.failed + frame else it.failed)
        }
    }

    /** Wie lange der DWD nach einem Fehler Ruhe hat. */
    private class Retries {
        private var retriedSoon = false

        fun reset() {
            retriedSoon = false
        }

        fun pauseAfter(failure: IOException): Duration =
            when (failure) {
                is RadarUnavailableException -> REFRESH_INTERVAL.also { reset() }

                is SocketTimeoutException -> REFRESH_INTERVAL

                // Der DWD hat nicht geantwortet, oft nur ein Funkloch. Dann lohnt sich ein einziger früher Versuch.
                else -> if (retriedSoon) REFRESH_INTERVAL else RETRY_INTERVAL.also { retriedSoon = true }
            }
    }

    private companion object {
        /** Öfter soll niemand die Bilder beim DWD abrufen. */
        val REFRESH_INTERVAL: Duration = Duration.ofMinutes(5)
        val RETRY_INTERVAL: Duration = Duration.ofMinutes(1)
        const val PARALLEL_LOADS = 4

        /** Fehlen so viele Bilder, fehlt vermutlich der ganze Lauf, und weitere Fragen belasten den DWD nur. */
        const val MAX_MISSING = 4
    }
}
