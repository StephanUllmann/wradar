package io.github.stephanullmann.wradar.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.DisplayMetrics
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import io.github.stephanullmann.wradar.data.Marker
import io.github.stephanullmann.wradar.data.Position
import io.github.stephanullmann.wradar.data.RadarBounds
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconAnchor
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.rasterOpacity
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textOptional
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.ImageSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.hypot

private const val RADAR_ID = "radar"
const val RADAR_OPACITY = 0.7f
private const val EARTH_RADIUS_METERS = 6_378_137.0

private const val MARKERS_ID = "markers"
private const val PIN = "pin"
private const val SELECTED_PIN = "selected-pin"
private const val PIN_WIDTH_DP = 26f
private const val PIN_HEIGHT_DP = 32f

/** So weit neben Symbol und Name zählt ein Tipp noch. Mit dem Symbol sind das rund 48 dp. */
private const val TAP_MARGIN_DP = 11f
const val MARKER_FONT = "Noto Sans Bold"

/** Legt das Radarbild unter die Beschriftung der Karte. Ohne Bild verschwindet es. */
fun Style.showRadar(image: Bitmap?) {
    val source = getSourceAs<ImageSource>(RADAR_ID)
    when {
        image == null -> {
            removeLayer(RADAR_ID)
            removeSource(RADAR_ID)
        }

        source != null -> {
            source.setImage(image)
        }

        else -> {
            addSource(ImageSource(RADAR_ID, radarCorners(), image))
            val radar = RasterLayer(RADAR_ID, RADAR_ID).withProperties(rasterOpacity(RADAR_OPACITY))
            val firstLabel = layers.firstOrNull { it is SymbolLayer }
            if (firstLabel != null) addLayerBelow(radar, firstLabel.id) else addLayer(radar)
        }
    }
}

private fun radarCorners() =
    LatLngQuad(
        topLeft = mercatorToPosition(RadarBounds.WEST, RadarBounds.NORTH).toLatLng(),
        topRight = mercatorToPosition(RadarBounds.EAST, RadarBounds.NORTH).toLatLng(),
        bottomRight = mercatorToPosition(RadarBounds.EAST, RadarBounds.SOUTH).toLatLng(),
        bottomLeft = mercatorToPosition(RadarBounds.WEST, RadarBounds.SOUTH).toLatLng(),
    )

/** Rechnet Meter der Mercator-Projektion (EPSG:3857) in Breiten- und Längengrad um. */
fun mercatorToPosition(
    x: Double,
    y: Double,
) = Position(
    latitude = Math.toDegrees(2 * atan(exp(y / EARTH_RADIUS_METERS)) - PI / 2),
    longitude = Math.toDegrees(x / EARTH_RADIUS_METERS),
)

/** Legt die noch leere Ebene der Markierungen über alles andere, auch über das Radarbild. */
fun Style.addMarkerLayer(
    colors: ColorScheme,
    metrics: DisplayMetrics,
) {
    addImage(PIN, drawPin(metrics, scale = 1f, fill = colors.surface, edge = colors.onSurface))
    addImage(SELECTED_PIN, drawPin(metrics, scale = 1.35f, fill = colors.primary, edge = colors.surface))
    addSource(GeoJsonSource(MARKERS_ID))
    addLayer(
        SymbolLayer(MARKERS_ID, MARKERS_ID).withProperties(
            iconImage(get("pin")),
            iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            // Wird es eng, fällt der Name weg, nie das Symbol.
            iconAllowOverlap(true),
            textOptional(true),
            textField(get("name")),
            textFont(arrayOf(MARKER_FONT)),
            textSize(14f),
            textAnchor(Property.TEXT_ANCHOR_TOP),
            textOffset(arrayOf(0f, 0.1f)),
            textColor(colors.onSurface.toArgb()),
            textHaloColor(colors.surface.toArgb()),
            textHaloWidth(2f),
        ),
    )
}

fun Style.showMarkers(
    markers: List<Marker>,
    selectedId: String?,
    glyphRanges: Set<Int>,
) {
    val features =
        markers.map {
            Feature.fromGeometry(Point.fromLngLat(it.position.longitude, it.position.latitude)).apply {
                addStringProperty("id", it.id)
                addStringProperty("name", labelOf(it.name, glyphRanges))
                addStringProperty("pin", if (it.id == selectedId) SELECTED_PIN else PIN)
            }
        }
    getSourceAs<GeoJsonSource>(MARKERS_ID)?.setGeoJson(FeatureCollection.fromFeatures(features))
}

/**
 * Lässt Zeichen weg, für die keine Schriftdatei in der App liegt, etwa Emojis. MapLibre wartet sonst vergeblich auf die
 * Datei und zeigt so lange auch alle anderen Markierungen in der Nähe nicht. [glyphRanges] sind die Anfänge der
 * vorhandenen Bereiche zu je 256 Zeichen.
 */
fun labelOf(
    name: String,
    glyphRanges: Set<Int>,
) = name.filter { it.code / 256 * 256 in glyphRanges }.trim()

/** Die Kennung der Markierung, die dem Tipp am nächsten liegt, oder null. */
fun MapLibreMap.markerAt(
    point: LatLng,
    density: Float,
): String? {
    val tap = projection.toScreenLocation(point)
    val margin = TAP_MARGIN_DP * density
    return queryRenderedFeatures(RectF(tap.x - margin, tap.y - margin, tap.x + margin, tap.y + margin), MARKERS_ID)
        .minByOrNull {
            // Die Position ist die Spitze des Symbols, angetippt wird eher seine Mitte.
            val tip = projection.toScreenLocation((it.geometry() as Point).run { LatLng(latitude(), longitude()) })
            hypot(tip.x - tap.x, tip.y - PIN_HEIGHT_DP / 2 * density - tap.y)
        }?.getStringProperty("id")
}

/** Ein eckiges Schild, dessen Spitze auf die Stelle zeigt. */
private fun drawPin(
    metrics: DisplayMetrics,
    scale: Float,
    fill: Color,
    edge: Color,
): Bitmap {
    val unit = metrics.density * scale
    val bitmap = createBitmap((PIN_WIDTH_DP * unit).toInt(), (PIN_HEIGHT_DP * unit).toInt())
    bitmap.density = metrics.densityDpi
    val outline =
        Path().apply {
            moveTo(2f, 2f)
            lineTo(24f, 2f)
            lineTo(24f, 19f)
            lineTo(13f, 30f)
            lineTo(2f, 19f)
            close()
        }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    Canvas(bitmap).apply {
        scale(unit, unit)
        drawPath(outline, paint.apply { color = fill.toArgb() })
        paint.color = edge.toArgb()
        drawRect(9f, 7f, 17f, 15f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f
        drawPath(outline, paint)
    }
    return bitmap
}
