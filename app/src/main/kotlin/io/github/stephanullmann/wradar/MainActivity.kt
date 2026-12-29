package io.github.stephanullmann.wradar

import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.stephanullmann.wradar.data.LocationRepository
import io.github.stephanullmann.wradar.data.MapLibreStorage
import io.github.stephanullmann.wradar.data.MapPackage
import io.github.stephanullmann.wradar.data.MarkerStore
import io.github.stephanullmann.wradar.data.NetworkRepository
import io.github.stephanullmann.wradar.data.RadarCache
import io.github.stephanullmann.wradar.data.RadarRepository
import io.github.stephanullmann.wradar.data.WeatherPlaces
import io.github.stephanullmann.wradar.data.WeatherRepository
import io.github.stephanullmann.wradar.state.MapViewModel
import io.github.stephanullmann.wradar.ui.MapScreen
import io.github.stephanullmann.wradar.ui.WradarTheme
import java.io.File

/** Einstiegspunkt der App. Hier werden die Schichten von Hand verbunden. */
class MainActivity : ComponentActivity() {
    private val viewModel: MapViewModel by viewModels {
        viewModelFactory {
            initializer {
                // Das ViewModel überlebt die Activity, darf sie also nicht festhalten.
                val radarRepository = RadarRepository()
                val network = NetworkRepository(applicationContext)
                // Vorab gelesen: In den Lambdas unten hielte applicationContext die Activity fest.
                val assets = applicationContext.assets
                val mapPackage =
                    MapPackage(
                        name = BuildConfig.MAP_PACKAGE,
                        open = { assets.open("map/package.db") },
                        storage = MapLibreStorage(applicationContext),
                        temporaryFile = File(cacheDir, "map-package.db"),
                        lastRecheckFile = File(filesDir, "last-tile-recheck"),
                        cleanUpFile = File(filesDir, "map-clean-up"),
                    )
                MapViewModel(
                    positions = LocationRepository(applicationContext).positions(),
                    connection = network.connection,
                    internetValidated = network.validated,
                    loadNewest = radarRepository::newestMeasurement,
                    loadImage = radarRepository::image,
                    radarCache =
                        RadarCache(
                            directory = File(cacheDir, "radar"),
                            bootCount = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT),
                        ),
                    markerStore = MarkerStore(File(filesDir, "markers.txt")),
                    nearestPlace = WeatherPlaces({ assets.open("weather/places.txt") })::nearest,
                    loadForecast = WeatherRepository()::forecast,
                    installMap = mapPackage::install,
                    recheckTiles = mapPackage::recheckTilesIfDue,
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // SystemBarStyle.auto legte hinter die Navigationsleiste einen Schleier.
        val transparentBars =
            if (resources.configuration.isNightModeActive) {
                SystemBarStyle.dark(Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            }
        enableEdgeToEdge(statusBarStyle = transparentBars, navigationBarStyle = transparentBars)
        setContent {
            WradarTheme {
                MapScreen(viewModel)
            }
        }
    }
}
