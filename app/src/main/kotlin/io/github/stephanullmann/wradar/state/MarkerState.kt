package io.github.stephanullmann.wradar.state

import io.github.stephanullmann.wradar.data.Marker
import io.github.stephanullmann.wradar.data.Position

data class MarkerState(
    /** Was wirklich gespeichert ist, nie eine Änderung, die noch scheitern kann. */
    val markers: List<Marker> = emptyList(),
    val selectedId: String? = null,
    val dialog: MarkerDialog? = null,
    val unreadable: Boolean = false,
    /** Bleibt gesetzt, bis die Oberfläche es gemeldet hat. */
    val saveFailed: Boolean = false,
) {
    val selected: Marker? get() = markers.find { it.id == selectedId }
}

/** Liegt im ViewModel, damit die Position nicht mit dem Zustand der Oberfläche gesichert wird. */
sealed interface MarkerDialog {
    data class New(
        val position: Position,
    ) : MarkerDialog

    data class Rename(
        val marker: Marker,
    ) : MarkerDialog

    data class Delete(
        val marker: Marker,
    ) : MarkerDialog
}
