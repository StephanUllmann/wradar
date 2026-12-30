package io.github.stephanullmann.wradar.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    private val schemes = mapOf("hell" to LightColors, "dunkel" to DarkColors)

    private fun contrast(
        one: Color,
        other: Color,
    ): Float {
        val (darker, lighter) = listOf(one.luminance(), other.luminance()).sorted()
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    private fun assertContrast(
        minimum: Float,
        foreground: Color,
        background: Color,
        what: String,
    ) = contrast(foreground, background).let { assertTrue("$what: nur $it : 1", it >= minimum) }

    @Test
    fun `text is readable on every surface`() {
        for ((mode, colors) in schemes) {
            assertContrast(4.5f, colors.onSurface, colors.surface, "$mode, Leiste")
            assertContrast(4.5f, colors.onSurfaceVariant, colors.surface, "$mode, leisere Schrift")
            assertContrast(4.5f, colors.onSecondaryContainer, colors.secondaryContainer, "$mode, Vorhersage")
            assertContrast(4.5f, colors.onErrorContainer, colors.errorContainer, "$mode, Meldung")
            assertContrast(4.5f, colors.onError, colors.error, "$mode, veraltetes Bild")
            assertContrast(4.5f, colors.inverseOnSurface, colors.inverseSurface, "$mode, Hinweis")
        }
    }

    @Test
    fun `symbols and bars stand out`() {
        for ((mode, colors) in schemes) {
            assertContrast(3f, colors.onPrimaryContainer, colors.primaryContainer, "$mode, Symbol im Standort-Knopf")
            assertContrast(3f, colors.primaryContainer, colors.background, "$mode, Standort-Knopf auf der Karte")
            assertContrast(3f, colors.outline, colors.surface, "$mode, Balken einer Messung")
            assertContrast(3f, colors.secondary, colors.surface, "$mode, Balken einer Vorhersage")
            assertContrast(3f, colors.primary, colors.surface, "$mode, ausgewählte Markierung und ihr Rand")
            assertContrast(3f, colors.onSurface, colors.surface, "$mode, Wettersymbol")
            assertContrast(3f, colors.onSurface, colors.background, "$mode, Rand einer Markierung auf der Karte")
            assertContrast(3f, colors.tertiary, colors.surface, "$mode, Unterstreichung")
            assertContrast(3f, colors.error, colors.errorContainer, "$mode, Warnsymbol und Rand einer Meldung")
        }
    }

    /** Durch das Feld der Quellenangabe scheint die Karte, schlimmstenfalls mit Regen. */
    @Test
    fun `the attribution is readable on any rain`() {
        for ((mode, colors) in schemes) {
            for (rain in RAIN_CLASSES) {
                val map = Color(rain.color).copy(alpha = RADAR_OPACITY).compositeOver(colors.background)
                val field = colors.surface.copy(alpha = ATTRIBUTION_OPACITY).compositeOver(map)
                assertContrast(4.5f, colors.onSurface, field, "$mode, Quellenangabe auf Regen ab ${rain.from}")
            }
        }
    }

    @Test
    fun `missing data stands out on the map and is no rain colour`() {
        for ((mode, colors) in schemes) {
            val stripe = colors.noData.copy(alpha = RADAR_OPACITY).compositeOver(colors.background)
            // Weniger als bei Symbolen, denn die Streifen sollen schwächer sein als Regen.
            assertContrast(2.5f, stripe, colors.background, "$mode, Schraffur")
            // Neutral: Rot, Grün und Blau liegen nah beieinander. Bei jeder Regenfarbe sind sie weit auseinander.
            assertTrue(mode, spread(colors.noData) < 0.35f)
            assertTrue(RAIN_CLASSES.all { spread(Color(it.color)) > 0.5f })
        }
    }

    private fun spread(color: Color) = listOf(color.red, color.green, color.blue).run { max() - min() }

    @Test
    fun `no role keeps the purple of Material`() {
        for ((colors, material) in listOf(LightColors to lightColorScheme(), DarkColors to darkColorScheme())) {
            val roles = ColorScheme::class.java.methods.filter { it.name.startsWith("get") && it.returnType == Long::class.java }
            assertEquals(48, roles.size)
            for (role in roles) {
                val color = role.invoke(colors) as Long
                val allowed = color in setOf(Color.White, Color.Black).map { it.value.toLong() }
                assertTrue(role.name, allowed || color != role.invoke(material))
            }
        }
    }
}
