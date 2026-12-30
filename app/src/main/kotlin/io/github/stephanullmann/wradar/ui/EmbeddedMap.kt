package io.github.stephanullmann.wradar.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.stephanullmann.wradar.R
import io.github.stephanullmann.wradar.data.Position
import io.github.stephanullmann.wradar.data.RadarBounds
import io.github.stephanullmann.wradar.state.MapViewModel
import io.github.stephanullmann.wradar.state.MarkerState
import io.github.stephanullmann.wradar.state.Viewport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.log.Logger
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.tile.TileOperation
import java.io.IOException
import java.nio.ByteBuffer

private const val LIGHT_STYLE_URL = "asset://map/style.json"
private const val DARK_STYLE_URL = "asset://map/style-dark.json"
private const val VISIBLE_WIDTH_METERS = 100_000.0
private val GERMANY = LatLngBounds.from(latNorth = 55.1, lonEast = 15.1, latSouth = 47.2, lonWest = 5.8)

/** Bettet die klassische Android-View von MapLibre in Compose ein und hält sie auf dem gewünschten Ausschnitt. */
@Composable
fun EmbeddedMap(
    viewport: Viewport,
    mapReady: Boolean,
    markers: MarkerState,
    viewModel: MapViewModel,
    onRadarShown: (ShownRadar?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val mapView = rememberMapView()
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var shownViewport by remember { mutableStateOf<Viewport?>(null) }

    AndroidView(factory = { mapView }, modifier = modifier.onSizeChanged { size = it })

    LaunchedEffect(mapView) {
        mapView.addOnTileActionListener { operation, _, _, _, _, _, _ ->
            when (operation) {
                TileOperation.Error -> viewModel.onTileFailed()
                TileOperation.LoadFromNetwork -> viewModel.onTileLoaded()
                else -> Unit
            }
        }
        mapView.getMapAsync { loadedMap ->
            loadedMap.addOnCameraMoveStartedListener { reason ->
                if (reason == REASON_API_GESTURE) {
                    loadedMap.cameraPosition.let { viewModel.onUserMoveStarted(it.center(), it.zoom) }
                }
            }
            loadedMap.addOnCameraIdleListener {
                loadedMap.cameraPosition.let { viewModel.onCameraIdle(it.center(), it.zoom) }
            }
            loadedMap.addOnMapLongClickListener { point ->
                viewModel.onMapLongPressed(point.wrap().let { Position(it.latitude, it.longitude) })
                true
            }
            loadedMap.addOnMapClickListener { point ->
                viewModel.onMapTapped(loadedMap.markerAt(point, mapView.pixelRatio))
                true
            }
            map = loadedMap
        }
    }

    // Wechselt das System zwischen hell und dunkel, entsteht die Karte neu, wie beim Drehen.
    val styleUrl = if (isSystemInDarkTheme()) DARK_STYLE_URL else LIGHT_STYLE_URL

    val colors = MaterialTheme.colorScheme
    val metrics = LocalResources.current.displayMetrics
    val assets = LocalContext.current.assets

    // Erst mit dem richtigen Ausschnitt, sonst fragt MapLibre zuerst Kacheln für den Golf von Guinea an.
    val hasViewport = shownViewport != null
    LaunchedEffect(map, mapReady, hasViewport) {
        if (mapReady && hasViewport) {
            map?.setStyle(styleUrl) {
                it.addMarkerLayer(colors, metrics)
                style = it
            }
        }
    }

    LaunchedEffect(style, markers.markers, markers.selectedId) {
        style?.showMarkers(markers.markers, markers.selectedId)
    }

    LaunchedEffect(style) {
        val currentStyle = style ?: return@LaunchedEffect
        val germany = withContext(Dispatchers.IO) { readGermany(assets.open("radar/germany.txt")) }
        viewModel.radar.showPositions(
            read = { frame ->
                val png = viewModel.radarPng(frame)
                val bitmap = png?.let { decode(it, germany, hatch = colors.noData.toArgb()) }
                if (png != null && bitmap == null) viewModel.onRadarUnreadable(frame)
                bitmap
            },
            show = { frame, bitmap ->
                currentStyle.showRadar(bitmap)
                // MapLibre hat jetzt eine eigene Kopie. Ohne recycle() lägen bald viele Bilder zu je 5,6 MB herum.
                bitmap?.recycle()
                onRadarShown(frame?.let { ShownRadar(it, hasImage = bitmap != null) })
            },
        )
    }

    LaunchedEffect(map, size, viewport) {
        val currentMap = map
        if (currentMap == null || size.width == 0 || size.height == 0) return@LaunchedEffect
        val previousViewport = shownViewport
        shownViewport = viewport

        val update =
            when (viewport) {
                Viewport.Germany -> {
                    CameraUpdateFactory.newLatLngBounds(GERMANY, 0)
                }

                is Viewport.Around -> {
                    val mapWidthDp = size.width.toDouble() / mapView.pixelRatio
                    val latitude = viewport.position.latitude
                    CameraUpdateFactory.newLatLngZoom(
                        viewport.position.toLatLng(),
                        zoomForVisibleWidth(VISIBLE_WIDTH_METERS, latitude, mapWidthDp),
                    )
                }

                is Viewport.Chosen -> {
                    // Diesen Ausschnitt hat die Karte schon, außer sie ist nach dem Drehen neu entstanden.
                    if (previousViewport != null) return@LaunchedEffect
                    CameraUpdateFactory.newLatLngZoom(viewport.center.toLatLng(), viewport.zoom)
                }
            }
        if (previousViewport == null || previousViewport == Viewport.Germany) {
            currentMap.moveCamera(update)
        } else {
            currentMap.animateCamera(update)
        }
    }
}

/** Liefert das bereinigte Bild oder null, wenn die Datei beschädigt oder unvollständig ist. */
private suspend fun decode(
    png: ByteArray,
    germany: BooleanArray,
    hatch: Int,
): Bitmap? =
    withContext(Dispatchers.Default) {
        try {
            val bitmap =
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(png))) { decoder, _, _ ->
                    // An die Bildpunkte im Speicher der Grafikkarte käme weder MapLibre noch cleanRadar heran.
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = true
                }
            // Auf eine andere Größe passt der Umriss Deutschlands nicht.
            if (bitmap.width != RadarBounds.WIDTH || bitmap.height != RadarBounds.HEIGHT) {
                bitmap.recycle()
                return@withContext null
            }
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            cleanRadar(pixels, germany, hatch)
            bitmap.setPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            bitmap
        } catch (_: IOException) {
            null
        }
    }

/** Eine MapView kennt den Lebenszyklus der Activity nicht von selbst, sie muss jeden Wechsel gesagt bekommen. */
@Composable
private fun rememberMapView(): MapView {
    val context = LocalContext.current
    val description = stringResource(R.string.map_description)
    val background = MaterialTheme.colorScheme.background.toArgb()
    val mapView =
        remember {
            MapLibre.getInstance(context)
            // MapLibre protokolliert sonst die Adressen der Kartenkacheln, und die verraten den Standort.
            Logger.setVerbosity(Logger.NONE)
            val options =
                MapLibreMapOptions
                    .createFromAttributes(context)
                    // Die Quellenangabe steht als Text dauerhaft auf der Karte, statt hinter dem Info-Knopf von MapLibre.
                    .attributionEnabled(false)
                    .logoEnabled(false)
                    // Norden bleibt oben und die Karte flach, sonst gäbe es keine eindeutige sichtbare Breite.
                    .rotateGesturesEnabled(false)
                    .tiltGesturesEnabled(false)
                    // MapLibre deckt die Fläche bis zum ersten Kartenbild ab, sonst in einem hellen Grau.
                    .foregroundLoadColor(background)
            MapView(context, options).apply {
                contentDescription = description
                onCreate(null)
            }
        }
    DisposableEffect(mapView) {
        onDispose { mapView.onDestroy() }
    }
    LifecycleStartEffect(mapView) {
        mapView.onStart()
        onStopOrDispose { mapView.onStop() }
    }
    LifecycleResumeEffect(mapView) {
        mapView.onResume()
        onPauseOrDispose { mapView.onPause() }
    }
    return mapView
}

fun Position.toLatLng() = LatLng(latitude, longitude)

private fun CameraPosition.center() = checkNotNull(target).let { Position(it.latitude, it.longitude) }
