package io.github.stephanullmann.wradar.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.stephanullmann.wradar.R
import io.github.stephanullmann.wradar.data.RADAR_STEP
import io.github.stephanullmann.wradar.data.RadarFrame
import io.github.stephanullmann.wradar.state.RadarState
import kotlinx.coroutines.flow.filterIsInstance
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** Die Leiste am unteren Rand. Ihre Uhrzeit gehört zum Bild auf der Karte ([shown]), nicht zur Stellung des Reglers. */
@Composable
fun RadarControls(
    radar: RadarState,
    shown: ShownRadar?,
    online: Boolean,
    onPlayPause: () -> Unit,
    onSliderGrabbed: () -> Unit,
    onTimeChosen: (Instant) -> Unit,
    legendShown: Boolean,
    onToggleLegend: () -> Unit,
) {
    Surface(Modifier.fillMaxWidth()) {
        HorizontalDivider()
        Column(
            Modifier
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(start = 10.dp, top = 6.dp, end = 10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadarStatus(radar, shown, online, Modifier.weight(1f))
                val legendAction = stringResource(if (legendShown) R.string.legend_hide else R.string.legend_show)
                TextButton(
                    onToggleLegend,
                    Modifier.semantics { contentDescription = legendAction },
                    shape = RectangleShape,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    UnderlinedText(AnnotatedString(stringResource(R.string.legend_unit)), LocalTextStyle.current)
                }
            }
            if (radar.position != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Von sich aus ist der Knopf nur 40 dp breit und hoch, mit einem Rand, der nicht zu ihm gehört.
                    IconButton(onPlayPause, Modifier.size(48.dp), shape = RectangleShape) {
                        if (radar.playing) {
                            Icon(painterResource(R.drawable.ic_pause), stringResource(R.string.pause))
                        } else {
                            Icon(painterResource(R.drawable.ic_play), stringResource(R.string.play))
                        }
                    }
                    RadarSlider(radar, radar.position ?: return@Row, onSliderGrabbed, onTimeChosen, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun RadarStatus(
    radar: RadarState,
    shown: ShownRadar?,
    online: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    // Kommt nach langer Pause ein neuer Lauf, liegt das alte Bild noch einen Augenblick lang auf der Karte.
    val outdated = shown != null && (radar.outdated || shown.frame !in radar.frames)
    // Das Feld ist nur so breit wie sein Text.
    Box(modifier, Alignment.CenterStart) {
        val style = MaterialTheme.typography.titleMedium
        if (shown != null) {
            // Unsichtbar der längste Text: Sonst hüpft die Leiste bei großer Schrift zwischen einer und zwei Zeilen.
            val longest = describe(shown.frame.copy(run = Instant.EPOCH), hasImage = true, radar, outdated)
            Text(
                emphasizeTime(longest, shown.frame, outdated),
                Modifier.padding(horizontal = 10.dp, vertical = 3.dp).alpha(0f).clearAndSetSemantics {},
                style = style,
            )
        }
        Surface(
            color =
                when {
                    outdated -> colors.error
                    shown?.frame?.isForecast == true -> colors.secondaryContainer
                    else -> colors.surface
                },
        ) {
            Box(Modifier.padding(horizontal = 10.dp, vertical = 3.dp), Alignment.CenterStart) {
                if (shown != null) {
                    Text(emphasizeTime(describe(shown.frame, shown.hasImage, radar, outdated), shown.frame, outdated), style = style)
                } else {
                    // Eine Karte ohne Radar sähe sonst nach „kein Regen“ aus.
                    val loading = online && !radar.refreshFailed
                    Text(stringResource(if (loading) R.string.radar_loading else R.string.radar_none), style = style)
                }
            }
        }
    }
}

/** Die Uhrzeit groß und halbfett. Dadurch hebt sie sich genug ab, und das Komma danach entfällt. */
@Composable
private fun emphasizeTime(
    description: String,
    frame: RadarFrame,
    outdated: Boolean,
) = buildAnnotatedString {
    val time = timeOf(frame, outdated)
    append(description.substringBefore(time))
    withStyle(MaterialTheme.typography.titleLarge.toSpanStyle()) { append("$time ") }
    append(description.substringAfter(time).removePrefix(", "))
}

/** Ein veraltetes Bild kann von gestern sein, deshalb steht dann das Datum dabei. */
@Composable
private fun timeOf(
    frame: RadarFrame,
    outdated: Boolean,
) = stringResource(
    R.string.radar_time,
    DateTimeFormatter
        .ofPattern(if (outdated) "dd.MM., HH:mm" else "HH:mm")
        .withZone(ZoneId.systemDefault())
        .format(frame.time),
)

@Composable
private fun describe(
    frame: RadarFrame,
    hasImage: Boolean,
    radar: RadarState,
    outdated: Boolean,
): String {
    val time = timeOf(frame, outdated)
    val kind = stringResource(if (frame.isForecast) R.string.radar_forecast else R.string.radar_measurement, time)
    val text = if (outdated) stringResource(R.string.radar_outdated, kind) else kind
    return when {
        hasImage -> text
        radar.isAwaited(frame) -> stringResource(R.string.radar_image_loading, text)
        else -> stringResource(R.string.radar_image_missing, text)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RadarSlider(
    radar: RadarState,
    position: RadarFrame,
    onGrabbed: () -> Unit,
    onTimeChosen: (Instant) -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    LaunchedEffect(interactions) {
        interactions.interactions.filterIsInstance<DragInteraction.Start>().collect { onGrabbed() }
    }
    val label = stringResource(R.string.radar_slider)
    val value = describe(position, position in radar.available, radar, radar.outdated)
    Slider(
        value = radar.frames.indexOf(position).toFloat(),
        onValueChange = { onTimeChosen(radar.frames[it.roundToInt()].time) },
        // Für TalkBack reicht der Regler auf jeder Seite 10 dp weiter, als man sieht. Links läge er sonst über dem Knopf.
        modifier =
            modifier.padding(start = 10.dp, end = 4.dp).semantics {
                contentDescription = label
                // Ohne diese Angabe läse TalkBack nur eine Prozentzahl vor.
                stateDescription = value
            },
        interactionSource = interactions,
        steps = radar.frames.size - 2,
        valueRange = 0f..radar.frames.lastIndex.toFloat(),
        thumb = { RadarThumb() },
        track = { RadarTrack(radar, position) },
    )
}

/** Der Griff von Material ist rund. Der Rand in der Farbe der Leiste hält ihn von den Balken frei. */
@Composable
private fun RadarThumb() {
    val colors = MaterialTheme.colorScheme
    val color = if (isSystemInDarkTheme()) Color.White else colors.onSurface
    Box(
        Modifier
            .background(colors.surface)
            .padding(horizontal = 2.5.dp, vertical = 1.dp)
            .size(4.dp, 35.dp)
            .background(color),
    )
}

/** Ein Balken je Bild: hoch, wenn es da ist, sonst flach. Vorhersagen haben eine eigene Farbe. */
@Composable
private fun RadarTrack(
    radar: RadarState,
    position: RadarFrame,
) {
    val colors = MaterialTheme.colorScheme
    val nowText =
        rememberTextMeasurer().measure(
            stringResource(R.string.radar_now),
            MaterialTheme.typography.labelMedium.copy(color = colors.onSurface),
        )
    val textHeight = with(LocalDensity.current) { nowText.size.height.toDp() }
    // Der Griff ragt 18,5 dp über die Mitte hinaus; mit 40 dp bleibt er unter „jetzt“.
    Canvas(Modifier.fillMaxWidth().height(textHeight * 2 + 40.dp)) {
        val stepWidth = size.width / (radar.frames.size - 1)
        radar.frames.forEachIndexed { index, frame ->
            // Dort steht der Griff. Im Querformat sähe der Balken links und rechts daneben hervor.
            if (frame == position) return@forEachIndexed
            val barHeight = (if (frame in radar.available) 16.dp else 3.dp).toPx()
            drawRect(
                color = if (frame.isForecast) colors.secondary else colors.outline,
                topLeft = Offset((index - BAR_WIDTH / 2) * stepWidth, center.y - barHeight / 2),
                size = Size(BAR_WIDTH * stepWidth, barHeight),
            )
        }
        val steps = radar.now?.let { Duration.between(radar.frames.first().time, it).toMillis().toFloat() / RADAR_STEP.toMillis() }
        // Sind die Bilder sehr alt, liegt „jetzt“ hinter dem Ende des Reglers.
        if (steps != null && steps <= radar.frames.lastIndex) {
            val x = steps * stepWidth
            drawLine(colors.onSurface, Offset(x, 0f), Offset(x, center.y + 12.dp.toPx()), strokeWidth = 1.5.dp.toPx())
            drawText(nowText, topLeft = Offset(minOf(x + 4.dp.toPx(), size.width - nowText.size.width), 0f))
        }
    }
}

/** Anteil am Abstand zweier Bilder. */
private const val BAR_WIDTH = 0.6f
