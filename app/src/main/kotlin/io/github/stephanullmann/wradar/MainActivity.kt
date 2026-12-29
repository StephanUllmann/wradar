package io.github.stephanullmann.wradar

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.stephanullmann.wradar.data.LocationRepository
import io.github.stephanullmann.wradar.data.NetworkRepository
import io.github.stephanullmann.wradar.data.RadarRepository
import io.github.stephanullmann.wradar.state.MapViewModel
import io.github.stephanullmann.wradar.ui.MapScreen

/** Einstiegspunkt der App. Hier werden die Schichten von Hand verbunden. */
class MainActivity : ComponentActivity() {
    private val viewModel: MapViewModel by viewModels {
        viewModelFactory {
            initializer {
                // Das ViewModel überlebt die Activity, darf sie also nicht festhalten.
                MapViewModel(
                    positions = LocationRepository(applicationContext).positions(),
                    online = NetworkRepository(applicationContext).online,
                    loadRadar = RadarRepository()::newestMeasurement,
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Die Karte ist immer hell, also brauchen die Systemleisten auch im Dunkelmodus dunkle Symbole.
        val darkIcons = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = darkIcons, navigationBarStyle = darkIcons)
        setContent {
            MaterialTheme {
                MapScreen(viewModel)
            }
        }
    }
}
