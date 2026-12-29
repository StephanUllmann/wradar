package io.github.stephanullmann.wradar.ui

import androidx.compose.ui.graphics.Color
import io.github.stephanullmann.wradar.data.RadarBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MapStyleTest {
    private val light = File("src/main/assets/map/style.json").readText()
    private val dark = File("src/main/assets/map/style-dark.json").readText()

    /** Alle Werte unter diesem Namen, in der Reihenfolge des Kartenstils. */
    private fun String.values(name: String) = Regex(""""$name": (.*?),?\n""").findAll(this).map { it.groupValues[1] }.toList()

    /** Entfernt alle paint-Blöcke, damit nur Aufbau, Quellen, Filter, Zoomgrenzen und Beschriftung übrig bleiben. */
    private fun String.withoutPaint(): String = replace(Regex("""\n      "paint": \{[\s\S]*?\n      \}"""), "")

    @Test
    fun `both styles read the same tiles, fonts and symbols`() {
        assertEquals(light.substringBefore("\"layers\""), dark.substringBefore("\"layers\""))
        for (name in listOf("id", "type", "source", "source-layer", "minzoom", "maxzoom")) {
            assertTrue(name, light.values(name).isNotEmpty())
            assertEquals(name, light.values(name), dark.values(name))
        }
        // Bis auf Farben und den helleren Ortspunkt im dunklen Stil müssen beide Stile übereinstimmen (auch Filter).
        val normalizeDarkDots = { s: String ->
            s
                .replace("\"dot_11\"", "\"circle_11_black\"")
                .replace(Regex(""""icon-size": [0-9.]+"""), "\"icon-size\": 0")
        }
        assertEquals(
            light.withoutPaint().replace(Regex(""""icon-size": [0-9.]+"""), "\"icon-size\": 0"),
            normalizeDarkDots(dark.withoutPaint()),
        )
        assertTrue("dot_11 fehlt im dunklen Stil", "\"dot_11\"" in dark)
        assertTrue("dot_11 fehlt in den Symbolen", "\"dot_11\"" in File("src/main/assets/map/sprites/ofm.json").readText())
    }

    /** Sonst blitzt beim Öffnen zwischen Startbildschirm, Fenster und Karte eine andere Farbe auf. */
    @Test
    fun `the window has the colour of the map`() {
        for ((style, folder, colors) in listOf(Triple(light, "values", LightColors), Triple(dark, "values-night", DarkColors))) {
            val map = style.values("background-color").single().trim('"')
            val window = Regex(""""map_background">(#\w+)<""").find(File("src/main/res/$folder/colors.xml").readText())
            assertEquals(map.uppercase(), window?.groupValues?.get(1))
            assertEquals(Color("FF${map.drop(1)}".toLong(16)), colors.background)
        }
    }

    /** Gelbe und orange Linien sähen aus wie starker Regen. */
    @Test
    fun `no line on the map is as colourful as rain`() {
        for (color in light.values("line-color") + dark.values("line-color")) {
            val rgb =
                Regex(""""#(..)(..)(..)"""")
                    .matchEntire(color)
                    ?.destructured
                    ?.toList()
                    ?.map { it.toInt(16) }
            assertTrue(color, rgb != null && rgb.max() - rgb.min() < 64)
        }
    }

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

    @Test
    fun `a marker label keeps what the font in the app can draw`() {
        val glyphRanges =
            File("src/main/assets/map/glyphs/$MARKER_FONT")
                .list()
                .orEmpty()
                .map { it.substringBefore("-").toInt() }
                .toSet()
        assertEquals("Gärtnerei Groß ÄÖÜ é ł", labelOf("Gärtnerei Groß ÄÖÜ é ł", glyphRanges))
        assertEquals("Garten", labelOf("🌻 Garten ❤️", glyphRanges))
        assertEquals("", labelOf("花園", glyphRanges))
    }
}
