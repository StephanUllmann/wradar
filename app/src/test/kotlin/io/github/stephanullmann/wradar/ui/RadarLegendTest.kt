package io.github.stephanullmann.wradar.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RadarLegendTest {
    /** Antwort von maps.dwd.de auf GetLegendGraphic mit format=application/json, abgerufen am 29.12.2026. */
    private val dwdLegend = checkNotNull(javaClass.getResource("/dwd-legend.json")).readText()

    @Test
    fun `matches the legend of the weather service`() {
        val rows = Regex(""""label": "\D*([0-9.]+).*",\s*"quantity": "[^"]*",\s*"color": "#(\w+)"""").findAll(dwdLegend)
        val classes = rows.map { RainClass(it.groupValues[1].toDouble(), "FF${it.groupValues[2]}".toLong(16)) }.toList()
        assertEquals(15, classes.size)
        assertEquals(classes, RAIN_CLASSES)
    }
}
