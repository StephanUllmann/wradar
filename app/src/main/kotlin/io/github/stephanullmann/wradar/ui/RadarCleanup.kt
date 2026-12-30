package io.github.stephanullmann.wradar.ui

import io.github.stephanullmann.wradar.data.RadarBounds
import java.io.InputStream
import kotlin.math.abs

/** So zeichnet der DWD Flächen ohne Daten: das Grau #7D7D7D mit 30 % Deckkraft, nach dem Runden im fertigen Bild. */
private const val NO_DATA = 0x4D7E7E7E
private const val NO_DATA_ALPHA = (NO_DATA ushr 24) / 255f
private const val NO_DATA_PREMUL = (NO_DATA and 0xFF) * NO_DATA_ALPHA

/** Die Linie, die der DWD um die Daten zieht. */
private const val LINE = 0xFFFB00FF.toInt()
private const val LINE_RED = LINE shr 16 and 0xFF
private const val LINE_GREEN = LINE shr 8 and 0xFF
private const val LINE_BLUE = LINE and 0xFF

/** Ab diesem Anteil der Linienfarbe gehört ein Bildpunkt zur Linie selbst, darunter ist er höchstens ihr weicher Rand. */
private const val LINE_CORE = 0.5f

/** Fast reine Linie. Die Regenfarbe darunter ginge im Runden unter und wäre geraten. */
private const val LINE_ONLY = 0.95f

/** So weit darf eine Mischfarbe von der errechneten abweichen. In echten Bildern ist es weniger als 1,3. */
private const val MIX_TOLERANCE = 2.5f

/** Wie viel von der Linie in einem Bildpunkt steckt und welche Regenfarbe darunter liegt, falls es eine gibt. */
private class LineMix(
    val share: Float,
    val rain: Int?,
)

private val RAIN_COLORS = RAIN_CLASSES.map { it.color.toInt() }.toIntArray().apply { sort() }

/** Liest `assets/radar/germany.txt`: für jeden Bildpunkt, ob er in Deutschland oder dem Streifen von 15 km liegt. */
fun readGermany(input: InputStream): BooleanArray {
    val germany = BooleanArray(RadarBounds.WIDTH * RadarBounds.HEIGHT)
    input.bufferedReader().useLines { lines ->
        lines.forEachIndexed { row, line ->
            line.split(" ").filter { it.isNotEmpty() }.map { row * RadarBounds.WIDTH + it.toInt() }.chunked(2).forEach { (from, until) ->
                germany.fill(true, from, until)
            }
        }
    }
    return germany
}

/**
 * Entfernt das Grau und die Linie des DWD aus dem Bild, denn der Server kann sie nicht weglassen. Wo in [germany] keine
 * Daten sind, entstehen Streifen in der Farbe [hatch]. Regen unter der Linie kommt wieder zum Vorschein. Jede andere
 * Farbe bleibt stehen: Ändert der DWD seine Farben, soll man das sehen, statt dass Regen verschwindet.
 */
fun cleanRadar(
    pixels: IntArray,
    germany: BooleanArray,
    hatch: Int,
) {
    // shortcut: Die Streifen sind Teil des Bilds und wachsen beim Hineinzoomen mit. Stört das, braucht es dafür eine
    // eigene Ebene der Karte.
    fun noData(index: Int) = if (germany[index] && (index % RadarBounds.WIDTH + index / RadarBounds.WIDTH) % 6 < 2) hatch else 0

    val mixes = HashMap<Int, LineMix>()
    for (index in pixels.indices) {
        val color = pixels[index]
        when {
            color ushr 24 == 0 -> Unit
            // Ein Drittel des Bilds ist genau dieses Grau. Der schnelle Vergleich spart in der Animation viel Zeit.
            color == NO_DATA || color.isAlmostNoData() -> pixels[index] = noData(index)
            RAIN_COLORS.binarySearch(color) >= 0 -> Unit
            else -> lineMix(color)?.let { mixes[index] = it }
        }
    }

    fun isCore(index: Int) = mixes[index].let { it != null && it.share >= LINE_CORE }
    for ((index, mix) in mixes) {
        // Extremer Regen ähnelt der Linie. Eine Mischfarbe zählt deshalb nur direkt an ihr.
        val x = index % RadarBounds.WIDTH
        val onLine =
            (-1..1).any { row ->
                (-1..1).any { column -> x + column in 0..<RadarBounds.WIDTH && isCore(index + row * RadarBounds.WIDTH + column) }
            }
        if (onLine) pixels[index] = mix.rain ?: noData(index)
    }
}

/** Andere Geräte runden beim Entpacken vielleicht anders. */
private fun Int.isAlmostNoData() =
    this ushr 24 in 75..79 && (this shr 16 and 0xFF) in 124..128 && (this shr 8 and 0xFF) in 124..128 && (this and 0xFF) in 124..128

/** Zerlegt eine Farbe in Linie und Untergrund. Liefert null, wenn sie sich nicht so mischen lässt. */
private fun lineMix(color: Int): LineMix? {
    val red = color shr 16 and 0xFF
    val green = color shr 8 and 0xFF
    val blue = color and 0xFF
    val alpha = color ushr 24
    // Regen deckt immer. Unter einem durchscheinenden Bildpunkt liegt also nur Durchsichtiges oder das Grau ohne Daten.
    if (alpha < 255) {
        val opacity = alpha / 255f
        val premulRed = red * opacity
        val premulGreen = green * opacity
        val premulBlue = blue * opacity
        val overClear =
            maxOf(
                abs(premulRed - opacity * LINE_RED),
                abs(premulGreen - opacity * LINE_GREEN),
                abs(premulBlue - opacity * LINE_BLUE),
            )
        val overGreyShare = ((opacity - NO_DATA_ALPHA) / (1f - NO_DATA_ALPHA)).coerceIn(0f, 1f)
        val greyPart = (1f - overGreyShare) * NO_DATA_PREMUL
        val overGrey =
            maxOf(
                abs(premulRed - (overGreyShare * LINE_RED + greyPart)),
                abs(premulGreen - (overGreyShare * LINE_GREEN + greyPart)),
                abs(premulBlue - (overGreyShare * LINE_BLUE + greyPart)),
            )
        return when {
            overClear < MIX_TOLERANCE && overClear <= overGrey -> LineMix(opacity, rain = null)
            opacity >= NO_DATA_ALPHA - 0.02f && overGrey < MIX_TOLERANCE -> LineMix(overGreyShare, rain = null)
            else -> null
        }
    }
    var best: LineMix? = null
    var bestError = MIX_TOLERANCE
    for (rain in RAIN_COLORS) {
        val rainRed = rain shr 16 and 0xFF
        val rainGreen = rain shr 8 and 0xFF
        val rainBlue = rain and 0xFF
        val toRed = LINE_RED - rainRed
        val toGreen = LINE_GREEN - rainGreen
        val toBlue = LINE_BLUE - rainBlue
        val rawShare =
            ((red - rainRed) * toRed + (green - rainGreen) * toGreen + (blue - rainBlue) * toBlue).toFloat() /
                (toRed * toRed + toGreen * toGreen + toBlue * toBlue)
        // Nur echte Mischungen zwischen Regenfarbe und Linie zählen, keine Verlängerung über die Regenfarbe hinaus.
        if (rawShare <= 0f) continue
        val share = rawShare.coerceAtMost(1f)
        val error =
            maxOf(
                abs(rainRed + share * toRed - red),
                abs(rainGreen + share * toGreen - green),
                abs(rainBlue + share * toBlue - blue),
            )
        if (error < bestError) {
            bestError = error
            best = LineMix(share, rain.takeIf { share < LINE_ONLY })
        }
    }
    return best
}
