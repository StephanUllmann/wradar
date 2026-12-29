package io.github.stephanullmann.wradar.ui

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.stephanullmann.wradar.R
import io.github.stephanullmann.wradar.data.hasLocationPermission
import io.github.stephanullmann.wradar.state.MapViewModel
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun MapScreen(viewModel: MapViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val locationDenied = stringResource(R.string.location_denied)
    val locationUnknown = stringResource(R.string.location_unknown)

    var permissionGranted by remember { mutableStateOf(context.hasLocationPermission()) }
    val askOnFirstStart = rememberLauncherForActivityResult(RequestPermission()) { permissionGranted = it }
    val askOnTap =
        rememberLauncherForActivityResult(RequestPermission()) { granted ->
            permissionGranted = granted
            if (granted) {
                viewModel.followLocation()
            } else {
                scope.launch { snackbarHostState.showSnackbar(locationDenied) }
            }
        }

    // Nach einer Ablehnung fragt die App nicht von selbst noch einmal, erst wieder über den Standort-Knopf.
    val activity = LocalActivity.current
    var asked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val deniedBefore = activity?.shouldShowRequestPermissionRationale(ACCESS_COARSE_LOCATION) == true
        if (!permissionGranted && !asked && !deniedBefore) {
            asked = true
            askOnFirstStart.launch(ACCESS_COARSE_LOCATION)
        }
    }

    // Startet neu, wenn die Freigabe im Dialog erteilt wird oder die App wieder in den Vordergrund kommt.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, permissionGranted) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.observeDevice() }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    if (!context.hasLocationPermission()) {
                        askOnTap.launch(ACCESS_COARSE_LOCATION)
                    } else if (!viewModel.followLocation()) {
                        scope.launch { snackbarHostState.showSnackbar(locationUnknown) }
                    }
                },
            ) {
                Icon(painterResource(R.drawable.ic_my_location), stringResource(R.string.locate))
            }
        },
    ) { innerPadding ->
        EmbeddedMap(uiState.viewport, uiState.radar, viewModel, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            Column(Modifier.align(Alignment.TopCenter)) {
                if (!uiState.online) {
                    ProblemBanner(stringResource(R.string.offline))
                } else {
                    if (uiState.mapFailed) ProblemBanner(stringResource(R.string.map_failed))
                    if (uiState.radarFailed) ProblemBanner(stringResource(R.string.radar_failed))
                }
            }
            // Rechts bleibt Platz für den Standort-Knopf.
            Column(Modifier.align(Alignment.BottomStart).padding(start = 8.dp, end = 88.dp, bottom = 8.dp)) {
                val radar = uiState.radar
                if (radar != null) {
                    // Ein veraltetes Bild kann von gestern sein, deshalb steht dann das Datum dabei.
                    val (text, pattern) =
                        if (uiState.radarOutdated) {
                            R.string.radar_outdated to "dd.MM., HH:mm"
                        } else {
                            R.string.radar_time to "HH:mm"
                        }
                    val time = DateTimeFormatter.ofPattern(pattern).withZone(ZoneId.systemDefault()).format(radar.time)
                    RadarStatus(stringResource(text, time), uiState.radarOutdated)
                } else if (uiState.online && !uiState.radarFailed) {
                    // Eine Karte ohne Radar sähe sonst nach „kein Regen“ aus.
                    RadarStatus(stringResource(R.string.radar_loading))
                }
                MapAttribution()
            }
        }
    }
}

@Composable
private fun ProblemBanner(text: String) {
    Surface(
        modifier = Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Text(text, Modifier.padding(16.dp))
    }
}

@Composable
private fun RadarStatus(
    text: String,
    warning: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.padding(bottom = 8.dp),
        color = if (warning) colors.errorContainer else colors.surface,
        shape = MaterialTheme.shapes.small,
    ) {
        Text(
            text,
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

@Composable
private fun MapAttribution() {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
        shape = MaterialTheme.shapes.extraSmall,
    ) {
        Text(
            AnnotatedString.fromHtml(stringResource(R.string.map_attribution)),
            Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}
