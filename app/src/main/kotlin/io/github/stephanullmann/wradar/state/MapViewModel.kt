package io.github.stephanullmann.wradar.state

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.stephanullmann.wradar.data.Connection
import io.github.stephanullmann.wradar.data.Forecast
import io.github.stephanullmann.wradar.data.Marker
import io.github.stephanullmann.wradar.data.MarkerStore
import io.github.stephanullmann.wradar.data.NewestMeasurement
import io.github.stephanullmann.wradar.data.Position
import io.github.stephanullmann.wradar.data.RadarArrival
import io.github.stephanullmann.wradar.data.RadarCache
import io.github.stephanullmann.wradar.data.RadarFrame
import io.github.stephanullmann.wradar.data.normalizeMarkerName
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.UUID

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
    /** Erst dann darf die Karte Kacheln anfragen. Vorher holte sie aus dem Netz, was die App gerade einspielt. */
    val mapReady: Boolean = false,
    val mapFailed: Boolean = false,
)

/**
 * Überlebt das Drehen des Geräts, die Activity nicht. Der Zustand liegt nur im Speicher: Ein gesicherter
 * Kartenausschnitt wäre ein gespeicherter Standort.
 */
class MapViewModel(
    private val positions: Flow<Position>,
    private val connection: Flow<Connection>,
    private val internetValidated: Flow<Boolean>,
    loadNewest: suspend (now: Instant, known: Instant?) -> NewestMeasurement,
    loadImage: suspend (RadarFrame) -> ByteArray,
    radarCache: RadarCache,
    private val markerStore: MarkerStore,
    nearestPlace: suspend (Position) -> String?,
    loadForecast: suspend (placeId: String) -> Forecast,
    private val installMap: suspend () -> Boolean,
    private val recheckTiles: suspend () -> Unit,
    /** Zeit seit dem Start des Geräts. Anders als die Uhrzeit lässt sie sich nicht verstellen. */
    private val elapsedMillis: () -> Long = SystemClock::elapsedRealtime,
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(MapUiState())
    val uiState: StateFlow<MapUiState> = mutableUiState.asStateFlow()

    private val mutableRadar = MutableStateFlow(RadarState())
    val radar: StateFlow<RadarState> = mutableRadar.asStateFlow()

    private val mutableMarkers = MutableStateFlow(MarkerState())
    val markers: StateFlow<MarkerState> = mutableMarkers.asStateFlow()

    private val mutableWeather = MutableStateFlow(WeatherState())
    val weather: StateFlow<WeatherState> = mutableWeather.asStateFlow()

    private val weatherLoader = WeatherLoader(mutableWeather, nearestPlace, loadForecast, elapsedMillis)
    private val loader = RadarLoader(mutableRadar, loadNewest, loadImage, radarCache, elapsedMillis)
    private var lastPosition: Position? = null
    private var mapInstalled = false

    init {
        // Hier und nicht in der Oberfläche, damit das Drehen des Geräts das Einspielen nicht abbricht.
        viewModelScope.launch {
            mapInstalled = withTimeoutOrNull(MAX_INSTALL_MS) { installMap() } ?: false
            mutableUiState.update { it.copy(mapReady = true) }
        }
        viewModelScope.launch {
            try {
                val stored = markerStore.read()
                mutableMarkers.update { it.copy(markers = stored) }
            } catch (_: IOException) {
                mutableMarkers.update { it.copy(unreadable = true) }
            }
        }
    }

    /**
     * Lädt Radarbilder und Wetter und spielt die Bilder ab, solange jemand zuhört. Die kurze Nachfrist überbrückt das
     * Drehen des Geräts, damit ein laufender Download dabei nicht abbricht und die Animation nicht stockt.
     */
    private val updates =
        channelFlow<Unit> {
            launch { loader.keepLoaded(connection) }
            launch { weatherLoader.keepLoaded(markers.map { it.selected }, connection) }
            launch { radar.map { it.playing }.distinctUntilChanged().collectLatest { playing -> if (playing) play() } }
        }.shareIn(viewModelScope, SharingStarted.WhileSubscribed(ROTATION_GRACE_MS))

    /** Läuft, solange die Oberfläche sichtbar ist. Im Hintergrund fragt die App also keinen Standort ab und lädt nichts. */
    suspend fun observeDevice() {
        coroutineScope {
            launch { positions.collect(::onPosition) }
            launch { connection.collect { value -> mutableUiState.update { it.copy(online = value != Connection.NONE) } } }
            launch { updates.collect {} }
            launch {
                // Ohne Internet ließe sich nichts prüfen, und die gespeicherten Kacheln wären trotzdem gesperrt.
                internetValidated.first { it }
                recheckTiles()
            }
            launch { radar.map { it.arrival }.distinctUntilChanged().collectLatest(::keepTime) }
            launch {
                while (true) {
                    mutableWeather.update { it.copy(deviceTime = Instant.now()) }
                    delay(CLOCK_INTERVAL_MS)
                }
            }
        }
    }

    /** Führt die Uhrzeit nach. An ihr hängen die Marke „jetzt“ und die Frage, ob die Bilder veraltet sind. */
    private suspend fun keepTime(arrival: RadarArrival?) {
        while (true) {
            val now = arrival?.timeAt(elapsedMillis()) ?: return
            // Im selben Augenblick kann schon eine neue Messung angekommen sein.
            mutableRadar.update { if (it.arrival === arrival) it.copy(now = now) else it }
            // Aufgerundet, sonst endet das Warten Bruchteile einer Millisekunde zu früh und beginnt noch einmal.
            val untilOutdated =
                Duration.between(now, arrival.run + RadarState.OUTDATED_AFTER).plusNanos(999_999).toMillis()
            delay(if (untilOutdated in 1..<CLOCK_INTERVAL_MS) untilOutdated else CLOCK_INTERVAL_MS)
        }
    }

    private suspend fun play() {
        while (true) {
            delay(FRAME_MS)
            nextPlayable()?.let { frame -> mutableRadar.update { it.choose(frame.time) } }
        }
    }

    /** Das nächste Bild, das da ist oder gleich ankommt. Alle anderen überspringt die Animation. */
    private suspend fun nextPlayable(): RadarFrame? {
        var frame = radar.value.position ?: return null
        repeat(radar.value.frames.size - 1) {
            frame = radar.value.after(frame)
            withTimeoutOrNull(MAX_WAIT_MS) { radar.first { !it.isAwaited(frame) } }
            if (frame in radar.value.available) return frame
        }
        return null
    }

    fun onPlayPause() = mutableRadar.update { it.copy(playing = !it.playing, used = true) }

    /** Der Nutzer hat den Regler angefasst, vielleicht ohne ihn schon bis zum nächsten Bild zu bewegen. */
    fun onSliderGrabbed() = mutableRadar.update { it.copy(playing = false, used = true) }

    fun onTimeChosen(time: Instant) = mutableRadar.update { it.copy(playing = false, used = true).choose(time) }

    /** Wer auf der neuesten Messung steht, folgt ihr. */
    private fun RadarState.choose(time: Instant) = copy(chosenTime = time.takeIf { it != arrival?.run })

    suspend fun radarPng(frame: RadarFrame): ByteArray? = loader.read(frame)

    /** Das Bild ließ sich nicht darstellen, die Datei ist also beschädigt. */
    suspend fun onRadarUnreadable(frame: RadarFrame) = loader.onUnreadable(frame)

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

    fun onTileLoaded() = mutableUiState.update { it.copy(mapFailed = false) }

    /** Mit eingespieltem Paket bleibt die gröbere Karte stehen, ohne bliebe die Fläche ohne Erklärung leer. */
    fun onTileFailed() = mutableUiState.update { it.copy(mapFailed = it.online && !mapInstalled) }

    fun onMapLongPressed(position: Position) = showDialog(MarkerDialog.New(position))

    /** Ohne [id] ging der Tipp auf eine freie Stelle. */
    fun onMapTapped(id: String?) = mutableMarkers.update { it.copy(selectedId = id) }

    fun onRename(marker: Marker) = showDialog(MarkerDialog.Rename(marker))

    fun onDelete(marker: Marker) = showDialog(MarkerDialog.Delete(marker))

    fun onDialogDismissed() = showDialog(null)

    /** Setzt eine neue Markierung oder benennt die vorhandene um, je nach Dialog. */
    fun onNameConfirmed(input: String) {
        // Eingefügter Text kann Zeilenumbrüche enthalten.
        val name = normalizeMarkerName(input)
        if (name.isEmpty()) return
        when (val dialog = markers.value.dialog) {
            is MarkerDialog.New -> {
                val marker = Marker(UUID.randomUUID().toString(), name, dialog.position)
                changeMarkers { it + marker }
            }

            is MarkerDialog.Rename -> {
                changeMarkers { all -> all.map { if (it.id == dialog.marker.id) it.copy(name = name) else it } }
            }

            else -> return
        }
    }

    fun onDeleteConfirmed() {
        val dialog = markers.value.dialog as? MarkerDialog.Delete ?: return
        changeMarkers { all -> all.filter { it.id != dialog.marker.id } }
    }

    fun onSaveFailureShown() = mutableMarkers.update { it.copy(saveFailed = false) }

    /** Zeigt eine Änderung erst, wenn sie gespeichert ist. */
    private fun changeMarkers(change: (List<Marker>) -> List<Marker>) {
        showDialog(null)
        viewModelScope.launch {
            try {
                val saved = markerStore.change(change)
                mutableMarkers.update { it.copy(markers = saved, unreadable = false) }
            } catch (_: IOException) {
                mutableMarkers.update { it.copy(saveFailed = true) }
            }
        }
    }

    private fun showDialog(dialog: MarkerDialog?) = mutableMarkers.update { it.copy(dialog = dialog) }

    private fun showViewport(viewport: Viewport) = mutableUiState.update { it.copy(viewport = viewport) }

    private companion object {
        const val ROTATION_GRACE_MS = 2_000L
        const val CLOCK_INTERVAL_MS = 60_000L

        /** Normal ist etwa eine Sekunde. Danach kommt die Karte aus dem Netz. */
        const val MAX_INSTALL_MS = 30_000L

        /** 37 Bilder in rund zehn Sekunden. */
        const val FRAME_MS = 270L

        /** So lange wartet die Animation auf ein Bild, das noch unterwegs ist. */
        const val MAX_WAIT_MS = 2_000L
    }
}
