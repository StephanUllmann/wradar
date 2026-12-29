package io.github.stephanullmann.wradar.ui

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.content.res.Configuration.ORIENTATION_LANDSCAPE
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextRange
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

const val ATTRIBUTION_OPACITY = 0.82f

@Composable
fun MapScreen(viewModel: MapViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val radar by viewModel.radar.collectAsStateWithLifecycle()
    val weather by viewModel.weather.collectAsStateWithLifecycle()
    val markers by viewModel.markers.collectAsStateWithLifecycle()
    // Nach dem Drehen ist die neue Karte erst einmal leer, deshalb überlebt dieser Zustand nicht.
    var shownRadar by remember { mutableStateOf<ShownRadar?>(null) }
    var legendShown by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val locationDenied = stringResource(R.string.location_denied)
    val locationUnknown = stringResource(R.string.location_unknown)
    val saveFailed = stringResource(R.string.marker_save_failed)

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

    LaunchedEffect(markers.saveFailed) {
        if (markers.saveFailed) {
            snackbarHostState.showSnackbar(saveFailed)
            viewModel.onSaveFailureShown()
        }
    }

    // Startet neu, wenn die Freigabe im Dialog erteilt wird oder die App wieder in den Vordergrund kommt.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, permissionGranted) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.observeDevice() }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) { Notice(it.visuals.message) } },
        bottomBar = {
            RadarControls(
                radar = radar,
                shown = shownRadar,
                online = uiState.online,
                onPlayPause = viewModel::onPlayPause,
                onSliderGrabbed = viewModel::onSliderGrabbed,
                onTimeChosen = viewModel::onTimeChosen,
                legendShown = legendShown,
                onToggleLegend = { legendShown = !legendShown },
            )
        },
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
        EmbeddedMap(
            uiState.viewport,
            uiState.mapReady,
            markers,
            viewModel,
            onRadarShown = { shownRadar = it },
            Modifier.fillMaxSize(),
        )
        val landscape = LocalConfiguration.current.orientation == ORIENTATION_LANDSCAPE
        // Rechts bleibt Platz für den Standort-Knopf. Im Querformat hält ihn schon das Feld der Markierung frei.
        val endSpace = if (landscape && markers.selected != null) 8.dp else 88.dp
        val notices: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    // Bei großer Schrift ist manchmal nicht für alles Platz, dann lassen sich die Meldungen rollen.
                    Column(Modifier.align(Alignment.TopCenter).verticalScroll(rememberScrollState())) {
                        if (!uiState.online) {
                            ProblemBanner(stringResource(R.string.offline))
                        } else {
                            if (uiState.mapFailed) ProblemBanner(stringResource(R.string.map_failed))
                            if (radar.refreshFailed) ProblemBanner(stringResource(R.string.radar_failed))
                        }
                        if (markers.unreadable) ProblemBanner(stringResource(R.string.markers_unreadable))
                    }
                    // Die Legende liegt über den Meldungen, sonst wären bei großer Schrift ihre ersten Zeilen verdeckt.
                    if (legendShown) {
                        RadarLegend(Modifier.align(Alignment.BottomStart).padding(start = 8.dp, end = endSpace, top = 8.dp, bottom = 8.dp))
                    }
                }
                MapAttribution(Modifier.padding(start = 8.dp, end = endSpace, bottom = 8.dp))
            }
        }
        val panel: @Composable (Modifier) -> Unit = { modifier ->
            markers.selected?.let {
                // Im Querformat bliebe bei großer Schrift und zwei Zeilen vom Wetter kaum etwas zu sehen.
                val nameLines = if (landscape) 1 else 2
                MarkerPanel(it, weather.shownFor(it, radar), nameLines, viewModel::onRename, viewModel::onDelete, modifier.padding(8.dp))
            }
        }
        // Das Feld bekommt einen eigenen Platz, damit weder Meldungen noch Legende seine Knöpfe verdecken.
        val area = Modifier.fillMaxSize().padding(innerPadding)
        if (landscape) {
            Row(area) {
                notices(Modifier.weight(1f).fillMaxHeight())
                // Über dem Standort-Knopf wäre das Feld zu hoch, deshalb steht es links von ihm. Er ist 56 dp breit und
                // 16 dp vom Rand entfernt.
                panel(Modifier.padding(end = 72.dp))
            }
        } else {
            Column(area) {
                panel(Modifier.align(Alignment.End))
                notices(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }

    markers.dialog?.let {
        MarkerDialogs(it, viewModel::onNameConfirmed, viewModel::onDeleteConfirmed, viewModel::onDialogDismissed)
    }
}

/** Eine Snackbar ohne Schatten. Die von Material lässt sich ihren nicht nehmen. */
@Composable
private fun Notice(text: String) {
    Surface(Modifier.padding(12.dp).fillMaxWidth(), color = MaterialTheme.colorScheme.inverseSurface) {
        Text(text, Modifier.padding(horizontal = 16.dp, vertical = 14.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ProblemBanner(text: String) {
    Surface(
        modifier = Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.errorContainer,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.error),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 13.dp), Arrangement.spacedBy(12.dp)) {
            // Schmuck: Was los ist, steht im Text.
            Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Text(text)
        }
    }
}

@Composable
private fun MapAttribution(modifier: Modifier = Modifier) {
    // Eigener, leerer Stil: Sonst färbt Material die Links ein und unterstreicht sie selbst.
    val text = AnnotatedString.fromHtml(stringResource(R.string.map_attribution), TextLinkStyles(SpanStyle()))
    Surface(
        modifier,
        color = MaterialTheme.colorScheme.surface.copy(alpha = ATTRIBUTION_OPACITY),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        UnderlinedText(
            text,
            MaterialTheme.typography.labelSmall,
            Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            text.getLinkAnnotations(0, text.length).map { TextRange(it.start, it.end) },
        )
    }
}
