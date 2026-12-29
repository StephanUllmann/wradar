package io.github.stephanullmann.wradar.ui

import io.github.stephanullmann.wradar.data.RadarFrame
import io.github.stephanullmann.wradar.state.RadarState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Was gerade wirklich auf der Karte liegt. Ohne [hasImage] ist sie zu diesem Zeitpunkt noch leer. */
data class ShownRadar(
    val frame: RadarFrame,
    val hasImage: Boolean,
)

/**
 * Gibt den gewählten Zeitpunkt immer zusammen mit seinem Bild an [show] weiter, denn [read] braucht einen Moment.
 * Ein angefangenes Bild wird auch dann gezeigt, wenn der Regler schon weiter ist, erst danach kommt der neueste
 * Zeitpunkt. Abzubrechen hieße, bei schnellem Ziehen gar nichts zu zeigen.
 */
suspend fun <T : Any> Flow<RadarState>.showPositions(
    read: suspend (RadarFrame) -> T?,
    show: (RadarFrame?, T?) -> Unit,
) = map { state -> state.position to (state.position in state.available) }
    .distinctUntilChanged()
    .collect { (frame, isAvailable) -> show(frame, if (frame != null && isAvailable) read(frame) else null) }
