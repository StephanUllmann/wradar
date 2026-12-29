package io.github.stephanullmann.wradar.ui

import io.github.stephanullmann.wradar.data.RadarBounds
import org.junit.Assert.assertEquals
import org.junit.Test

class MapStyleTest {
    @Test
    fun `converts the corners of the radar image to degrees`() {
        // Vergleichswerte aus pyproj, EPSG:3857 nach EPSG:4326.
        val northWest = mercatorToPosition(RadarBounds.WEST, RadarBounds.NORTH)
        assertEquals(56.219403, northWest.latitude, 1e-6)
        assertEquals(1.463302, northWest.longitude, 1e-6)
        val southEast = mercatorToPosition(RadarBounds.EAST, RadarBounds.SOUTH)
        assertEquals(45.684606, southEast.latitude, 1e-6)
        assertEquals(18.731616, southEast.longitude, 1e-6)
    }
}
