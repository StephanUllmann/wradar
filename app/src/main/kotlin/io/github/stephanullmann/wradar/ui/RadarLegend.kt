package io.github.stephanullmann.wradar.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.stephanullmann.wradar.R
import java.text.NumberFormat
import java.util.Locale

/** Eine Farbe gilt ab dieser Regenmenge in mm/h bis zum Beginn der nächsten Klasse. */
data class RainClass(
    val from: Double,
    val color: Long,
)

/** Aus der Legende des DWD (GetLegendGraphic als JSON). Der Test vergleicht beide. */
val RAIN_CLASSES =
    listOf(
        RainClass(0.1, 0xFF33FFFF),
        RainClass(0.2, 0xFF1ACC9A),
        RainClass(0.4, 0xFF019934),
        RainClass(1.0, 0xFF4DB31B),
        RainClass(2.0, 0xFF99CC01),
        RainClass(3.0, 0xFFCCE601),
        RainClass(5.0, 0xFFFFFF01),
        RainClass(7.5, 0xFFFFC401),
        RainClass(10.0, 0xFFFF8901),
        RainClass(15.0, 0xFFFF4501),
        RainClass(30.0, 0xFFFE0000),
        RainClass(45.0, 0xFFE5004C),
        RainClass(75.0, 0xFFCC0098),
        RainClass(100.0, 0xFF6600CB),
        RainClass(150.0, 0xFF0000FE),
    )

/** Die Streifen, wo in Deutschland Daten fehlen: neutral, damit sie nicht wie Regen aussehen. */
val ColorScheme.noData get() = onSurfaceVariant

@Composable
fun RadarLegend(modifier: Modifier = Modifier) {
    val number = NumberFormat.getInstance(Locale.GERMANY)
    val colors = MaterialTheme.colorScheme
    Surface(modifier, border = BorderStroke(1.dp, colors.outlineVariant)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
            Text(
                stringResource(R.string.legend_title),
                Modifier.padding(bottom = 4.dp).semantics { heading() },
                style = MaterialTheme.typography.titleSmall,
            )
            RAIN_CLASSES.forEachIndexed { index, rainClass ->
                val from = number.format(rainClass.from)
                val next = RAIN_CLASSES.getOrNull(index + 1)
                LegendRow(
                    Modifier.background(Color(rainClass.color)),
                    if (next == null) {
                        stringResource(R.string.legend_from, from)
                    } else {
                        stringResource(R.string.legend_range, from, number.format(next.from))
                    },
                )
            }
            // Schraffiert wie auf der Karte und deshalb mit Rand.
            LegendRow(
                Modifier
                    .background(colors.background)
                    .background(stripes(colors.noData.copy(alpha = RADAR_OPACITY), period = with(LocalDensity.current) { 4.dp.toPx() }))
                    .border(1.dp, colors.outline),
                stringResource(R.string.legend_no_data),
            )
        }
    }
}

/** Schräge Streifen in der Richtung und mit dem Anteil von cleanRadar. */
private fun stripes(
    color: Color,
    period: Float,
) = Brush.linearGradient(
    0f to color,
    1 / 3f to color,
    1 / 3f to Color.Transparent,
    1f to Color.Transparent,
    start = Offset.Zero,
    end = Offset(period, period),
    tileMode = TileMode.Repeated,
)

@Composable
private fun LegendRow(
    field: Modifier,
    text: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(20.dp).then(field))
        Text(text, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
    }
}
