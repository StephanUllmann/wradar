package io.github.stephanullmann.wradar.ui

import io.github.stephanullmann.wradar.data.RadarBounds.EAST
import io.github.stephanullmann.wradar.data.RadarBounds.HEIGHT
import io.github.stephanullmann.wradar.data.RadarBounds.NORTH
import io.github.stephanullmann.wradar.data.RadarBounds.SOUTH
import io.github.stephanullmann.wradar.data.RadarBounds.WEST
import io.github.stephanullmann.wradar.data.RadarBounds.WIDTH
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.InputStream
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.tan

private const val HATCH = 0xFF123456.toInt()
private const val GREY = 0x4D7E7E7E
private const val LINE = 0xFFFB00FF.toInt()

class RadarCleanupTest {
    private val germany = readGermany(File("src/main/assets/radar/germany.txt").inputStream())
    private val rain = RAIN_CLASSES.map { it.color.toInt() }.toSet()

    /** Antworten von maps.dwd.de vom 30.12.2026: Messung von 05:55 UTC und die Vorhersage daraus für 07:55 UTC. */
    private val measurement = readPng("/dwd-measurement.png")
    private val forecast = readPng("/dwd-forecast.png")

    /** ImageIO fehlt in den Klassen von Android, gegen die der Test übersetzt wird, aber nicht im Java, das ihn ausführt. */
    private fun readPng(name: String): IntArray {
        val image =
            Class
                .forName(
                    "javax.imageio.ImageIO",
                ).getMethod("read", InputStream::class.java)
                .invoke(null, javaClass.getResourceAsStream(name))
        val int = Int::class.java
        return Class
            .forName("java.awt.image.BufferedImage")
            .getMethod("getRGB", int, int, int, int, IntArray::class.java, int, int)
            .invoke(image, 0, 0, WIDTH, HEIGHT, null, 0, WIDTH)
            // Android vergisst die Farbe völlig durchsichtiger Bildpunkte.
            .let { pixels -> (pixels as IntArray).map { if (it ushr 24 == 0) 0 else it }.toIntArray() }
    }

    private fun cleaned(pixels: IntArray) = pixels.copyOf().also { cleanRadar(it, germany, HATCH) }

    private fun indexOf(
        latitude: Double,
        longitude: Double,
    ): Int {
        val x = 6_378_137 * Math.toRadians(longitude)
        val y = 6_378_137 * ln(tan(PI / 4 + Math.toRadians(latitude) / 2))
        return ((NORTH - y) / (NORTH - SOUTH) * HEIGHT).toInt() * WIDTH + ((x - WEST) / (EAST - WEST) * WIDTH).toInt()
    }

    /** Alle Bildpunkte eines Quadrats um [center]. */
    private fun square(
        center: Int,
        radius: Int,
    ) = (-radius..radius).flatMap { row -> (-radius..radius).map { center + row * WIDTH + it } }

    /** Eine Datenlücke, wie der DWD sie zeichnet: Grau, darum die Linie mit weichen Rändern. */
    private fun IntArray.withGap(center: Int) =
        copyOf().also { pixels ->
            square(center, 22).forEach { pixels[it] = 0x20F700FF }
            square(center, 21).forEach { pixels[it] = LINE }
            square(center, 20).forEach { pixels[it] = 0x61A359A3 }
            square(center, 19).forEach { pixels[it] = GREY }
        }

    @Test
    fun `only rain remains of real images`() {
        for ((name, image) in mapOf("Messung" to measurement, "Vorhersage" to forecast)) {
            assertTrue(name, GREY in image && LINE in image)
            val result = cleaned(image)
            assertEquals(name, emptySet<Int>(), result.toSet() - rain - setOf(0, HATCH))
            val changed = image.indices.filter { image[it] in rain && result[it] != image[it] }
            assertEquals("$name, veränderter Regen", emptyList<Int>(), changed)
            val invented = image.indices.filter { image[it] ushr 24 in 0..<255 && result[it] in rain }
            assertEquals("$name, erfundener Regen", emptyList<Int>(), invented)
        }
    }

    @Test
    fun `a normal measurement has no stripes`() {
        assertFalse(HATCH in cleaned(measurement))
    }

    /** Zwei Stunden voraus lag der westliche Rand der Daten bei Aachen. */
    @Test
    fun `a forecast has stripes only in Germany and only without data`() {
        val result = cleaned(forecast)
        val striped = result.indices.filter { result[it] == HATCH }
        assertTrue(striped.size > 1000)
        assertTrue(striped.all { germany[it] && forecast[it] !in rain && forecast[it] ushr 24 != 0 })
    }

    @Test
    fun `a gap in Germany is striped and has no line`() {
        val center = indexOf(51.0, 10.0)
        val image = IntArray(WIDTH * HEIGHT).withGap(center)
        val result = cleaned(image)
        assertEquals(setOf(0, HATCH), result.toSet())
        // Ein Drittel der Fläche, und kein Fleck ohne Streifen.
        val striped = square(center, 22).count { result[it] == HATCH }
        assertEquals(1 / 3.0, striped / (45.0 * 45.0), 0.02)
        for (index in square(center, 16)) assertTrue((0..5).any { result[index + it] == HATCH })
    }

    @Test
    fun `a gap abroad shows nothing`() {
        val image = IntArray(WIDTH * HEIGHT).withGap(indexOf(50.0, 15.5))
        assertArrayEquals(IntArray(WIDTH * HEIGHT), cleaned(image))
    }

    @Test
    fun `rain under the line reappears`() {
        val center = indexOf(51.0, 10.0)
        // Farben aus echten Bildern: die Linie über Regen ab 0,1, ab 0,2 und ab 0,4 mm/h.
        val image = IntArray(WIDTH * HEIGHT)
        image[center] = LINE
        image[center + 1] = 0xFF35FDFF.toInt()
        image[center - 1] = 0xFF31B7A4.toInt()
        image[center + WIDTH] = 0xFF1B8949.toInt()
        val result = cleaned(image)
        assertEquals(RAIN_CLASSES.take(3).map { it.color.toInt() }, listOf(center + 1, center - 1, center + WIDTH).map { result[it] })
    }

    @Test
    fun `extreme rain and unknown colours stay even next to the line`() {
        val extreme = RAIN_CLASSES.map { it.color.toInt() }
        // Fremde Farben (auch in Verlängerung von Regen und Linie, durchscheinend violett, anderes Grau und Zweifarb-Mischungen).
        val unknown =
            listOf(
                0xFF8B4513.toInt(),
                0xFFFF69B4.toInt(),
                0x807E7E7E.toInt(),
                0x807E7D7E.toInt(),
                0xB3501050.toInt(),
                0xFFB40064.toInt(),
                0xFFE10028.toInt(),
                0xFF1C00B1.toInt(),
                0xFFFF00FF.toInt(),
                0xFFAD0051.toInt(),
            )
        for (color in extreme + unknown) {
            val center = indexOf(51.0, 10.0)
            val image = IntArray(WIDTH * HEIGHT)
            square(center, 5).forEach { image[it] = color }
            for (row in -5..5) image[center + row * WIDTH + 6] = LINE
            val result = cleaned(image)
            assertTrue(color.toHexString(), square(center, 5).all { result[it] == color })
            assertFalse(LINE in result)
        }
    }

    /** Eine neue Farbe für extremen Regen oder eine Mischung zweier Regenfarben könnte der Linie ähneln. */
    @Test
    fun `an unknown colour that resembles the line stays away from it`() {
        for (color in listOf(0xFFD000A2.toInt(), 0xFFA7598B.toInt())) {
            val image = IntArray(WIDTH * HEIGHT)
            square(indexOf(51.0, 10.0), 5).forEach { image[it] = color }
            assertArrayEquals(color.toHexString(), image, cleaned(image))
        }
    }

    @Test
    fun `almost pure line does not invent rain and rounded grey is still cleaned`() {
        val center = indexOf(51.0, 10.0)
        val image = IntArray(WIDTH * HEIGHT)
        // 97 % Linie auf #CC0098: gilt als reine Linie statt geratener Regen.
        image[center] = 0xFFFA00FC.toInt()
        // Leicht anders gerundetes Grau ohne Daten (z. B. nach Premultiply auf einem anderen Gerät).
        image[center + 1] = 0x4D7D7D7D
        image[center + 2] = 0x4C7C7C7C
        val result = cleaned(image)
        assertTrue(listOf(center, center + 1, center + 2).all { result[it] == 0 || result[it] == HATCH })
    }

    @Test
    fun `a gap surrounded by rain keeps the rain and stripes only the gap`() {
        val center = indexOf(51.0, 10.0)
        val rainColor = RAIN_CLASSES[12].color.toInt() // #CC0098
        val image = IntArray(WIDTH * HEIGHT)
        square(center, 25).forEach { image[it] = rainColor }
        // Datenlücke im Regen: innen Grau, darum Linie (teils über Regen gemischt).
        square(center, 21).forEach { image[it] = 0xFFE300CC.toInt() } // 50 % Linie + 50 % #CC0098
        square(center, 20).forEach { image[it] = LINE }
        square(center, 19).forEach { image[it] = 0x61A359A3 }
        square(center, 18).forEach { image[it] = GREY }
        val result = cleaned(image)
        assertEquals(setOf(0, HATCH, rainColor), result.toSet())
        assertTrue(square(center, 25).filterNot { it in square(center, 20) }.all { result[it] == rainColor })
        assertTrue(square(center, 18).any { result[it] == HATCH })
    }

    @Test
    fun `a line pixel at the right edge does not affect the left edge of the next row`() {
        val image = IntArray(WIDTH * HEIGHT)
        image[WIDTH - 1] = LINE
        image[WIDTH] = 0xFFD000A2.toInt()
        val result = cleaned(image)
        assertEquals(0xFFD000A2.toInt(), result[WIDTH])
    }

    @Test
    fun `the outline covers Germany and 15 kilometres around it`() {
        val inside =
            mapOf(
                "Berlin" to indexOf(52.52, 13.40),
                "Aachen" to indexOf(50.78, 6.08),
                "Helgoland" to indexOf(54.18, 7.89),
                "Garmisch-Partenkirchen" to indexOf(47.49, 11.10),
                "Salzburg" to indexOf(47.80, 13.04),
                "Stettin" to indexOf(53.43, 14.55),
            )
        val outside =
            mapOf(
                "Lüttich" to indexOf(50.63, 5.57),
                "Zürich" to indexOf(47.37, 8.54),
                "Prag" to indexOf(50.09, 14.42),
                "Kopenhagen" to indexOf(55.68, 12.57),
            )
        inside.forEach { (place, index) -> assertTrue(place, germany[index]) }
        outside.forEach { (place, index) -> assertFalse(place, germany[index]) }
        // Ein Bildpunkt ist rund 1 km² groß, Deutschland 357 000 km² und der Streifen etwa 15 km mal 3 800 km.
        assertEquals(415_000.0, germany.count { it }.toDouble(), 10_000.0)
    }
}
