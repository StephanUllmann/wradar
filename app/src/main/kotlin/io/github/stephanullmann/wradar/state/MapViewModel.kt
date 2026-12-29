package io.github.stephanullmann.wradar.state

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.stephanullmann.wradar.data.Position
import io.github.stephanullmann.wradar.data.RadarImage
import io.github.stephanullmann.wradar.data.RadarUnavailableException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.Duration

/** Der Ausschnitt, den die Karte zeigen soll. */
sealed interface Viewport {
    data object Germany : Viewport

    data class Around(
        val position: Position,
    ) : Viewport

    /** Vom Nutzer selbst gewählt. Neue Positionen ändern daran nichts. */
    data class Chosen(
        val center: Position,
        val zoom: Double,
    ) : Viewport
}

data class MapUiState(
    val viewport: Viewport = Viewport.Germany,
    val online: Boolean = true,
    val mapFailed: Boolean = false,
    val radar: RadarImage? = null,
    /** Neuere Bilder fehlen schon so lange, dass [radar] nicht mehr als aktuell gelten darf. */
    val radarOutdated: Boolean = false,
    val radarFailed: Boolean = false,
)

/**
 * Überlebt das Drehen des Geräts, die Activity nicht. Der Zustand liegt nur im Speicher: Ein gesicherter
 * Kartenausschnitt wäre ein gespeicherter Standort.
 */
class MapViewModel(
    private val positions: Flow<Position>,
    private val online: Flow<Boolean>,
    private val loadRadar: suspend () -> RadarImage,
    /** Zeit seit dem Start des Geräts. Anders als die Uhrzeit lässt sie sich nicht verstellen. */
    private val elapsedMillis: () -> Long = SystemClock::elapsedRealtime,
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(MapUiState())
    val uiState: StateFlow<MapUiState> = mutableUiState.asStateFlow()

    private var lastPosition: Position? = null
    private var nextRadarLoad = 0L
    private var radarOutdatedAt = 0L
    private var retriedRadarSoon = false

    /**
     * Lädt Radarbilder, solange jemand zuhört und ein Netz da ist. Die kurze Nachfrist überbrückt das Drehen des
     * Geräts, damit ein laufender Download dabei nicht abbricht und von vorn beginnt.
     */
    private val radarUpdates =
        flow<Unit> {
            online.distinctUntilChanged().collectLatest { isOnline -> if (isOnline) keepRadarCurrent() }
        }.shareIn(viewModelScope, SharingStarted.WhileSubscribed(ROTATION_GRACE_MS))

    /** Läuft, solange die Oberfläche sichtbar ist. Im Hintergrund fragt die App also keinen Standort ab und lädt nichts. */
    suspend fun observeDevice() {
        coroutineScope {
            launch { positions.collect(::onPosition) }
            launch { online.collect { value -> mutableUiState.update { it.copy(online = value) } } }
            launch { radarUpdates.collect {} }
            launch { uiState.map { it.radar }.distinctUntilChanged().collectLatest(::markWhenOutdated) }
        }
    }

    private suspend fun keepRadarCurrent() {
        while (true) {
            delay(nextRadarLoad - elapsedMillis())
            val pause =
                try {
                    onRadarLoaded(loadRadar())
                    retriedRadarSoon = false
                    REFRESH_INTERVAL
                } catch (_: RadarUnavailableException) {
                    onRadarFailed()
                    retriedRadarSoon = false
                    REFRESH_INTERVAL
                } catch (_: SocketTimeoutException) {
                    onRadarFailed()
                    REFRESH_INTERVAL
                } catch (_: IOException) {
                    // Der DWD hat nicht geantwortet, oft nur ein Funkloch. Dann lohnt sich ein einziger früher Versuch.
                    onRadarFailed()
                    if (retriedRadarSoon) REFRESH_INTERVAL else RETRY_INTERVAL.also { retriedRadarSoon = true }
                }
            nextRadarLoad = elapsedMillis() + pause.toMillis()
        }
    }

    private fun onRadarLoaded(image: RadarImage) {
        val untilOutdated = OUTDATED_AFTER - image.age
        radarOutdatedAt = elapsedMillis() + untilOutdated.toMillis()
        mutableUiState.update {
            it.copy(radar = image, radarOutdated = !untilOutdated.isPositive, radarFailed = false)
        }
    }

    private suspend fun markWhenOutdated(image: RadarImage?) {
        if (image == null) return
        delay(radarOutdatedAt - elapsedMillis())
        // Im selben Augenblick kann schon ein neues Bild angekommen sein.
        mutableUiState.update { if (it.radar === image) it.copy(radarOutdated = true) else it }
    }

    private fun onRadarFailed() = mutableUiState.update { it.copy(radarFailed = true) }

    /** Das geladene Bild ließ sich nicht darstellen. Seine Uhrzeit allein sähe nach „kein Regen“ aus. */
    fun onRadarUnreadable() = mutableUiState.update { it.copy(radar = null, radarFailed = true) }

    private fun onPosition(position: Position) {
        lastPosition = position
        if (uiState.value.viewport !is Viewport.Chosen) followLocation()
    }

    /** Zurück zum eigenen Standort und ihm wieder folgen. Liefert false, wenn noch keiner bekannt ist. */
    fun followLocation(): Boolean {
        val position = lastPosition
        showViewport(position?.let(Viewport::Around) ?: Viewport.Germany)
        return position != null
    }

    fun onUserMoveStarted(
        center: Position,
        zoom: Double,
    ) = showViewport(Viewport.Chosen(center, zoom))

    /** Die Karte steht still, nach einer Geste oder nach einem Schwenk der App. */
    fun onCameraIdle(
        center: Position,
        zoom: Double,
    ) {
        if (uiState.value.viewport is Viewport.Chosen) showViewport(Viewport.Chosen(center, zoom))
    }

    fun onMapLoaded() = mutableUiState.update { it.copy(mapFailed = false) }

    fun onMapFailed() = mutableUiState.update { it.copy(mapFailed = true) }

    private fun showViewport(viewport: Viewport) = mutableUiState.update { it.copy(viewport = viewport) }

    private companion object {
        /** Öfter soll niemand die Bilder beim DWD abrufen. */
        val REFRESH_INTERVAL: Duration = Duration.ofMinutes(5)
        val RETRY_INTERVAL: Duration = Duration.ofMinutes(1)

        /** Läuft alles normal, ist ein Bild höchstens gut 10 Minuten alt: bis zu 5 beim Erscheinen und 5 bis zum nächsten. */
        val OUTDATED_AFTER: Duration = Duration.ofMinutes(15)
        const val ROTATION_GRACE_MS = 2_000L
    }
}
