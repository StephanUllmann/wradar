package io.github.stephanullmann.wradar.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class VisibleWidthTest {
    @Test
    fun `shows the whole equator at zoom 0`() {
        assertEquals(0.0, zoomForVisibleWidth(40_075_016.686, latitude = 0.0, mapWidthDp = 512.0), 1e-9)
    }

    @Test
    fun `shows 100 km at every latitude and screen width`() {
        for (latitude in listOf(-33.9, 0.0, 47.3, 52.5, 55.0, 69.6)) {
            for (mapWidthDp in listOf(360.0, 411.0, 923.0)) {
                val zoom = zoomForVisibleWidth(100_000.0, latitude, mapWidthDp)
                assertEquals(
                    "latitude $latitude, width $mapWidthDp dp",
                    100_000.0,
                    distanceBetweenMapEdges(zoom, latitude, mapWidthDp),
                    100.0,
                )
            }
        }
    }

    /** Rechnet unabhängig vom Code nach: Längengrade an beiden Kartenrändern, dann Großkreis (Haversine). */
    private fun distanceBetweenMapEdges(
        zoom: Double,
        latitude: Double,
        mapWidthDp: Double,
    ): Double {
        val visibleLongitude = Math.toRadians(360 * mapWidthDp / (512 * 2.0.pow(zoom)))
        return 2 * 6_378_137.0 * asin(sqrt(cos(Math.toRadians(latitude)).pow(2) * sin(visibleLongitude / 2).pow(2)))
    }
}
