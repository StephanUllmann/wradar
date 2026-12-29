package io.github.stephanullmann.wradar.ui

import kotlin.math.cos
import kotlin.math.log2

private const val EQUATOR_METERS = 40_075_016.686

/** Bei Zoom 0 ist die ganze Welt in MapLibre 512 dp breit, jede weitere Stufe verdoppelt sie. */
private const val WORLD_WIDTH_DP = 512.0

/**
 * Die Zoomstufe, bei der die Karte [visibleMeters] Meter breit ist. Die Mercator-Projektion streckt die Welt
 * zu den Polen hin, deshalb hängt der Zoom vom Breitengrad ab.
 */
fun zoomForVisibleWidth(
    visibleMeters: Double,
    latitude: Double,
    mapWidthDp: Double,
): Double {
    val parallelMeters = EQUATOR_METERS * cos(Math.toRadians(latitude))
    return log2(parallelMeters / visibleMeters * mapWidthDp / WORLD_WIDTH_DP)
}
