package io.github.stephanullmann.wradar.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp

/** Unterstreicht, was man antippen kann. Compose selbst kann das nur in der Farbe der Schrift. */
@Composable
fun UnderlinedText(
    text: AnnotatedString,
    style: TextStyle,
    modifier: Modifier = Modifier,
    underlined: List<TextRange> = listOf(TextRange(0, text.length)),
) {
    val color = MaterialTheme.colorScheme.tertiary
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text,
        modifier.drawBehind {
            val shown = layout ?: return@drawBehind
            val gap = style.fontSize.toPx() * 0.22f
            for (range in underlined) {
                for (line in shown.getLineForOffset(range.min)..shown.getLineForOffset(range.max - 1)) {
                    val first = maxOf(range.min, shown.getLineStart(line))
                    val last = minOf(range.max, shown.getLineEnd(line, visibleEnd = true)) - 1
                    val y = shown.getLineBaseline(line) + gap
                    drawLine(
                        color,
                        Offset(shown.getBoundingBox(first).left, y),
                        Offset(shown.getBoundingBox(last).right, y),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
            }
        },
        style = style,
        onTextLayout = { layout = it },
    )
}
