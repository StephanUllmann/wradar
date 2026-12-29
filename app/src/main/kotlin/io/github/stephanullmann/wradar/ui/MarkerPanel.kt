package io.github.stephanullmann.wradar.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.github.stephanullmann.wradar.R
import io.github.stephanullmann.wradar.data.Marker
import io.github.stephanullmann.wradar.data.normalizeMarkerName
import io.github.stephanullmann.wradar.state.MarkerDialog
import io.github.stephanullmann.wradar.state.MarkerWeather

/** Das Feld zur ausgewählten Markierung. Es ist so breit wie seine Knöpfe, darüber hat der Name [nameLines] Zeilen. */
@Composable
fun MarkerPanel(
    marker: Marker,
    weather: MarkerWeather,
    nameLines: Int,
    onRename: (Marker) -> Unit,
    onDelete: (Marker) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier.widthIn(max = 360.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.width(IntrinsicSize.Min).padding(4.dp)) {
            // Reicht die Höhe nicht, rollt nur dieser Teil. Die Knöpfe bleiben immer sichtbar.
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(
                    marker.name,
                    Modifier.padding(start = 12.dp, top = 8.dp, end = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    maxLines = nameLines,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleLarge,
                )
                WeatherInfo(weather, Modifier.padding(horizontal = 12.dp))
            }
            Row {
                TextButton({ onRename(marker) }) { Text(stringResource(R.string.marker_rename), maxLines = 1) }
                TextButton({ onDelete(marker) }) { Text(stringResource(R.string.marker_delete), maxLines = 1) }
            }
        }
    }
}

@Composable
fun MarkerDialogs(
    dialog: MarkerDialog,
    onNameConfirmed: (String) -> Unit,
    onDeleteConfirmed: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (dialog) {
        is MarkerDialog.New -> {
            NameDialog(stringResource(R.string.marker_new_title), "", onNameConfirmed, onDismiss)
        }

        is MarkerDialog.Rename -> {
            NameDialog(stringResource(R.string.marker_rename_title), dialog.marker.name, onNameConfirmed, onDismiss)
        }

        is MarkerDialog.Delete -> {
            MarkerAlert(
                stringResource(R.string.marker_delete_title),
                confirmButton = { TextButton(onDeleteConfirmed) { Text(stringResource(R.string.marker_delete)) } },
                onDismiss,
            ) {
                Text(stringResource(R.string.marker_delete_text, dialog.marker.name))
            }
        }
    }
}

@Composable
private fun NameDialog(
    title: String,
    initialName: String,
    onConfirmed: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initialName, TextRange(initialName.length)))
    }
    val focus = remember { FocusRequester() }
    MarkerAlert(
        title,
        confirmButton = {
            TextButton({ onConfirmed(name.text) }, enabled = normalizeMarkerName(name.text).isNotEmpty()) {
                Text(stringResource(R.string.save))
            }
        },
        onDismiss,
    ) {
        OutlinedTextField(
            name,
            { name = it },
            Modifier.fillMaxWidth().focusRequester(focus),
            label = { Text(stringResource(R.string.marker_name)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            // Einen leeren Namen lehnt das ViewModel ab, der Dialog bleibt dann offen.
            keyboardActions = KeyboardActions { onConfirmed(name.text) },
        )
        LaunchedEffect(focus) { focus.requestFocus() }
    }
}

/**
 * Breiter, als Android Dialoge vorsieht: Im Querformat brächen bei großer Schrift sonst Titel und Knöpfe um und ließen
 * dem Inhalt keine Höhe.
 */
@Composable
private fun MarkerAlert(
    title: String,
    confirmButton: @Composable () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) = AlertDialog(
    onDismissRequest = onDismiss,
    confirmButton = confirmButton,
    modifier = Modifier.padding(horizontal = 24.dp),
    dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    title = { Text(title) },
    text = content,
    properties = DialogProperties(usePlatformDefaultWidth = false),
)
