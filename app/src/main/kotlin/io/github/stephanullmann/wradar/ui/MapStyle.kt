package io.github.stephanullmann.wradar.ui

import android.graphics.Bitmap
import io.github.stephanullmann.wradar.data.Position
import io.github.stephanullmann.wradar.data.RadarBounds
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.coalesce
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.layers.PropertyFactory.rasterOpacity
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.ImageSource
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.exp

private const val RADAR_ID = "radar"
private const val RADAR_OPACITY = 0.7f
private const val EARTH_RADIUS_METERS = 6_378_137.0

/** Der Stil bevorzugt englische Namen. Straßennummern haben kein „name“ in ihrer Beschriftung und bleiben. */
fun Style.useGermanNames() {
    // Den deutschen Namen führen die Kartendaten mal im einen, mal im anderen Feld.
    val germanName = textField(coalesce(get("name:de"), get("name_de"), get("name")))
    layers
        .filterIsInstance<SymbolLayer>()
        .filter {
            "name" in
                it.textField.expression
                    ?.toString()
                    .orEmpty()
        }.forEach { it.setProperties(germanName) }
}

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
