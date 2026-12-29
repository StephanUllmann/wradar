package io.github.stephanullmann.wradar.ui

import io.github.stephanullmann.wradar.R
import io.github.stephanullmann.wradar.state.MarkerWeather
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WeatherInfoTest {
    private fun look(
        code: Int?,
        cloudCover: Double? = 100.0,
        day: Boolean = true,
    ) = lookOf(MarkerWeather.Values(celsius = 5, code, cloudCover, day))

    /** Alle Codes aus der Tabelle „Verwendete Wetterzustandscodes in den MOSMIX-Vorhersagen“ des DWD. */
    @Test
    fun `every code of MOSMIX has a symbol`() {
        val symbols =
            mapOf(
                R.drawable.ic_weather_overcast to listOf(0, 1, 2, 3),
                R.drawable.ic_weather_fog to listOf(45, 49),
                R.drawable.ic_weather_rain to listOf(51, 53, 55, 61, 63, 65, 80, 81, 82),
                R.drawable.ic_weather_sleet to listOf(56, 57, 66, 67, 68, 69, 83, 84),
                R.drawable.ic_weather_snow to listOf(71, 73, 75, 85, 86),
                R.drawable.ic_weather_thunderstorm to listOf(95),
            )
        for ((icon, codes) in symbols) for (code in codes) assertEquals("Code $code", icon, look(code)?.icon)
        val words =
            symbols.values
                .flatten()
                .filter { it > 3 }
                .map { look(it)?.word }
        assertEquals("Jeder Code hat sein eigenes Wort", words.size, words.toSet().size)
    }

    @Test
    fun `the cloud cover decides when nothing falls`() {
        fun word(cloudCover: Double) = look(0, cloudCover)?.word
        assertEquals(R.string.weather_clear, word(12.0))
        assertEquals(R.string.weather_fair, word(12.5))
        assertEquals(R.string.weather_fair, word(56.25))
        assertEquals(R.string.weather_cloudy, word(57.0))
        assertEquals(R.string.weather_cloudy, word(87.0))
        assertEquals(R.string.weather_overcast, word(87.5))
    }

    @Test
    fun `day and night differ only while the sky is visible`() {
        assertEquals(R.drawable.ic_weather_clear_day, look(1, 0.0)?.icon)
        assertEquals(R.drawable.ic_weather_clear_night, look(1, 0.0, day = false)?.icon)
        for (cloudCover in listOf(30.0, 70.0)) {
            assertEquals(R.drawable.ic_weather_cloudy_day, look(1, cloudCover)?.icon)
            assertEquals(R.drawable.ic_weather_cloudy_night, look(1, cloudCover, day = false)?.icon)
        }
        assertEquals(look(1, 100.0), look(1, 100.0, day = false))
        assertEquals(look(61), look(61, day = false))
    }

    @Test
    fun `without a usable code there is no word`() {
        assertNull(look(null))
        assertNull(look(17))
        assertNull(look(2, cloudCover = null))
        assertEquals("Regen braucht keine Bewölkung", R.string.weather_rain, look(63, cloudCover = null)?.word)
    }

    @Test
    fun `negative temperatures have a real minus sign and zero has none`() {
        assertEquals("\u22123", signed(-3))
        assertEquals("0", signed(0))
        assertEquals("12", signed(12))
    }
}
