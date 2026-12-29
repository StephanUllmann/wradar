package io.github.stephanullmann.wradar.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WeatherPlacesTest {
    private val list = File("src/main/assets/weather/places.txt")

    private fun nearest(
        position: Position,
        lines: String = list.readText(),
    ) = runBlocking { WeatherPlaces({ lines.byteInputStream() }).nearest(position) }

    @Test
    fun `finds the nearest place in the list of the app`() {
        assertEquals("Berlin-Tempelhof", "10384", nearest(Position(52.473, 13.404)))
        assertEquals("Der Ort selbst", "10384", nearest(Position(52.4667, 13.4)))
    }

    @Test
    fun `the list reads degrees and minutes and stays within the radar image`() {
        val lines = list.readLines().map { it.split(" ") }
        assertTrue(lines.size > 1000)
        assertEquals(lines.size, lines.distinctBy { it[0] }.size)
        // Im Katalog steht Berlin-Tempelhof mit 52.28 und 13.24.
        assertEquals(listOf("52.4667", "13.4000"), lines.single { it[0] == "10384" }.drop(1))
        assertTrue(lines.all { (_, latitude, longitude) -> latitude.toDouble() in 45.6..56.3 && longitude.toDouble() in 1.4..18.8 })
    }

    /** Ein Grad nach Osten ist bei 60° Nord nur halb so weit wie eines nach Norden. */
    @Test
    fun `compares real distances and not degrees`() {
        val position = Position(60.0, 10.0)
        assertEquals("OST", nearest(position, "NORD 60.3000 10.0000\nOST 60.0000 10.4000"))
        assertEquals(55.6, distanceKm(position, Position(60.0, 11.0)), 0.1)
        assertEquals(111.2, distanceKm(position, Position(61.0, 10.0)), 0.1)
    }

    @Test
    fun `there is no weather more than 50 kilometres away`() {
        // Ein Breitengrad misst 111,2 km.
        assertEquals("ORT", nearest(Position(52.449, 13.0), "ORT 52.0000 13.0000"))
        assertNull(nearest(Position(52.451, 13.0), "ORT 52.0000 13.0000"))
        assertNull("Kalifornien", nearest(Position(39.3, -123.1)))
    }
}
