package io.github.stephanullmann.wradar.state

import androidx.lifecycle.ViewModel
import io.github.stephanullmann.wradar.data.Position
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
)

/**
 * Überlebt das Drehen des Geräts, die Activity nicht. Der Zustand liegt nur im Speicher: Ein gesicherter
 * Kartenausschnitt wäre ein gespeicherter Standort.
 */
class MapViewModel(
    private val positions: Flow<Position>,
    private val online: Flow<Boolean>,
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(MapUiState())
    val uiState: StateFlow<MapUiState> = mutableUiState.asStateFlow()

    private var lastPosition: Position? = null

    /** Läuft, solange die Oberfläche sichtbar ist. Im Hintergrund fragt die App also keinen Standort ab. */
    suspend fun observeDevice() {
        coroutineScope {
            launch { positions.collect(::onPosition) }
            launch { online.collect { value -> mutableUiState.update { it.copy(online = value) } } }
        }
    }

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
}
