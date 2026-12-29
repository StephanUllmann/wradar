package io.github.stephanullmann.wradar.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.stephanullmann.wradar.R

/** Aussehen aller Bedienelemente. Was die Farben bedeuten, steht in DESIGN.md. */
@Composable
fun WradarTheme(content: @Composable () -> Unit) {
    MaterialTheme(if (isSystemInDarkTheme()) DarkColors else LightColors, ANGULAR, SARABUN_TYPE, content)
}

val LightColors =
    colors(
        surface = Color(0xFFEFF1F5),
        map = Color(0xFFEFF1F5),
        divider = Color(0xFFBCC0CC),
        text = Color(0xFF4C4F69),
        quietText = Color(0xFF5C5F77),
        locate = Color(0xFF4A3A7C),
        onLocate = Color(0xFFFFFFFF),
        measurement = Color(0xFF6C6F85),
        forecast = Color(0xFF6A55A6),
        onForecast = Color(0xFFFFFFFF),
        forecastField = Color(0xFFE4DEF3),
        underline = Color(0xFF6A7EF0),
        onUnderline = Color(0xFF11111B),
        problem = Color(0xFFD20F39),
        onProblem = Color(0xFFFFFFFF),
        messageField = Color(0xFFEBE6F7),
    )

val DarkColors =
    colors(
        surface = Color(0xFF181825),
        map = Color(0xFF1E1E2E),
        divider = Color(0xFF45475A),
        text = Color(0xFFCDD6F4),
        quietText = Color(0xFFA6ADC8),
        locate = Color(0xFFCBA6F7),
        onLocate = Color(0xFF1C1733),
        measurement = Color(0xFFA6ADC8),
        forecast = Color(0xFFCBA6F7),
        onForecast = Color(0xFF1C1733),
        forecastField = Color(0xFF45475A),
        underline = Color(0xFFB4BEFE),
        onUnderline = Color(0xFF11111B),
        problem = Color(0xFFF38BA8),
        onProblem = Color(0xFF181825),
        messageField = Color(0xFF2D2746),
    )

/**
 * Verteilt die Farben auf alle Rollen von Material. Eine vergessene Rolle bekäme dort ein eigenes Violett, auch in
 * einem Bauteil, das die App erst später benutzt.
 */
private fun colors(
    surface: Color,
    /** Grundfarbe der Karte, dieselbe wie `background` im Kartenstil und `map_background` in colors.xml. */
    map: Color,
    divider: Color,
    text: Color,
    quietText: Color,
    locate: Color,
    onLocate: Color,
    measurement: Color,
    forecast: Color,
    onForecast: Color,
    forecastField: Color,
    underline: Color,
    onUnderline: Color,
    problem: Color,
    onProblem: Color,
    messageField: Color,
): ColorScheme =
    lightColorScheme(
        primary = locate,
        onPrimary = onLocate,
        primaryContainer = locate,
        onPrimaryContainer = onLocate,
        primaryFixed = locate,
        primaryFixedDim = locate,
        onPrimaryFixed = onLocate,
        onPrimaryFixedVariant = onLocate,
        inversePrimary = surface,
        secondary = forecast,
        onSecondary = onForecast,
        secondaryContainer = forecastField,
        onSecondaryContainer = text,
        secondaryFixed = forecastField,
        secondaryFixedDim = forecastField,
        onSecondaryFixed = text,
        onSecondaryFixedVariant = text,
        tertiary = underline,
        onTertiary = onUnderline,
        tertiaryContainer = underline,
        onTertiaryContainer = onUnderline,
        tertiaryFixed = underline,
        tertiaryFixedDim = underline,
        onTertiaryFixed = onUnderline,
        onTertiaryFixedVariant = onUnderline,
        background = map,
        onBackground = text,
        surface = surface,
        onSurface = text,
        surfaceVariant = surface,
        onSurfaceVariant = quietText,
        surfaceTint = surface,
        surfaceBright = surface,
        surfaceDim = surface,
        surfaceContainer = surface,
        surfaceContainerHigh = surface,
        surfaceContainerHighest = surface,
        surfaceContainerLow = surface,
        surfaceContainerLowest = surface,
        inverseSurface = text,
        inverseOnSurface = surface,
        error = problem,
        onError = onProblem,
        errorContainer = messageField,
        onErrorContainer = text,
        outline = measurement,
        outlineVariant = divider,
        scrim = Color.Black,
    )

private val ANGULAR = RoundedCornerShape(0).let { Shapes(it, it, it, it, it) }

private val SARABUN =
    FontFamily(
        Font(R.font.sarabun_regular, FontWeight.Normal),
        Font(R.font.sarabun_semibold, FontWeight.SemiBold),
    )

/** Nur die Stile, die die App und ihre Bauteile benutzen. Sarabun liegt in zwei Stärken bei, Material sieht oft 500 vor. */
private val SARABUN_TYPE =
    Typography().run {
        copy(
            headlineMedium = headlineMedium.sarabun(FontWeight.SemiBold),
            headlineSmall = headlineSmall.sarabun(FontWeight.SemiBold).copy(fontSize = 20.sp),
            titleLarge = titleLarge.sarabun(FontWeight.SemiBold).copy(fontSize = 20.sp),
            titleMedium = titleMedium.sarabun(FontWeight.Normal).copy(fontSize = 17.sp),
            titleSmall = titleSmall.sarabun(FontWeight.SemiBold),
            bodyLarge = bodyLarge.sarabun(FontWeight.Normal),
            bodyMedium = bodyMedium.sarabun(FontWeight.Normal),
            bodySmall = bodySmall.sarabun(FontWeight.Normal),
            labelLarge = labelLarge.sarabun(FontWeight.SemiBold).copy(fontSize = 15.sp),
            labelMedium = labelMedium.sarabun(FontWeight.SemiBold),
            labelSmall = labelSmall.sarabun(FontWeight.Normal),
        )
    }

private fun TextStyle.sarabun(weight: FontWeight) = copy(fontFamily = SARABUN, fontWeight = weight, letterSpacing = 0.sp)
