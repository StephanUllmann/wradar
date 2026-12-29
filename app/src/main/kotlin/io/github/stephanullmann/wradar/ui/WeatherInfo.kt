package io.github.stephanullmann.wradar.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.stephanullmann.wradar.R
import io.github.stephanullmann.wradar.state.MarkerWeather

/** Symbol und Temperatur groß, darunter die Wetterlage. Gibt es keine Werte, steht dort der Grund. */
@Composable
fun WeatherInfo(
    weather: MarkerWeather,
    modifier: Modifier = Modifier,
) {
    // Für TalkBack ein einziger Text. Er meldet sich nicht von selbst, sonst redete er während der Animation ständig.
    Column(modifier.semantics(mergeDescendants = true) {}) {
        when (weather) {
            MarkerWeather.Loading -> {
                QuietText(R.string.weather_loading)
            }

            MarkerWeather.Unavailable -> {
                QuietText(R.string.weather_unavailable)
            }

            MarkerWeather.NoPlace -> {
                QuietText(R.string.weather_no_place)
            }

            is MarkerWeather.Values -> {
                val look = lookOf(weather)
                Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    // Schmuck: Die Wetterlage steht darunter als Wort.
                    look?.let { Icon(painterResource(it.icon), contentDescription = null, Modifier.size(36.dp)) }
                    Text(
                        stringResource(R.string.weather_temperature, signed(weather.celsius)),
                        maxLines = 1,
                        style = MaterialTheme.typography.headlineMedium,
                    )
                }
                look?.let { QuietText(it.word) }
            }
        }
    }
}

@Composable
private fun QuietText(
    @StringRes text: Int,
) = Text(
    stringResource(text),
    Modifier.padding(top = 2.dp),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp),
)

/** Mit echtem Minuszeichen. Der Bindestrich wäre kürzer, und TalkBack ließe ihn aus. */
internal fun signed(number: Int) = number.toString().replace('-', '−')

internal data class WeatherLook(
    @StringRes val word: Int,
    @DrawableRes val icon: Int,
)

/** Wort und Symbol zu den Codes, die der DWD in MOSMIX benutzt. Null, wenn die Wetterlage fehlt oder unbekannt ist. */
internal fun lookOf(weather: MarkerWeather.Values): WeatherLook? =
    when (weather.code) {
        // Diese Codes sagen nur, wie sich die Bewölkung verändert.
        0, 1, 2, 3 -> weather.cloudCover?.let { skyOf(it, weather.day) }

        45 -> WeatherLook(R.string.weather_fog, R.drawable.ic_weather_fog)
        49 -> WeatherLook(R.string.weather_fog_rime, R.drawable.ic_weather_fog)

        51 -> WeatherLook(R.string.weather_drizzle_light, R.drawable.ic_weather_rain)
        53 -> WeatherLook(R.string.weather_drizzle, R.drawable.ic_weather_rain)
        55 -> WeatherLook(R.string.weather_drizzle_heavy, R.drawable.ic_weather_rain)
        61 -> WeatherLook(R.string.weather_rain_light, R.drawable.ic_weather_rain)
        63 -> WeatherLook(R.string.weather_rain, R.drawable.ic_weather_rain)
        65 -> WeatherLook(R.string.weather_rain_heavy, R.drawable.ic_weather_rain)
        80 -> WeatherLook(R.string.weather_rain_shower_light, R.drawable.ic_weather_rain)
        81 -> WeatherLook(R.string.weather_rain_shower, R.drawable.ic_weather_rain)
        82 -> WeatherLook(R.string.weather_rain_shower_heavy, R.drawable.ic_weather_rain)

        56 -> WeatherLook(R.string.weather_drizzle_freezing_light, R.drawable.ic_weather_sleet)
        57 -> WeatherLook(R.string.weather_drizzle_freezing, R.drawable.ic_weather_sleet)
        66 -> WeatherLook(R.string.weather_rain_freezing_light, R.drawable.ic_weather_sleet)
        67 -> WeatherLook(R.string.weather_rain_freezing, R.drawable.ic_weather_sleet)
        68 -> WeatherLook(R.string.weather_sleet_light, R.drawable.ic_weather_sleet)
        69 -> WeatherLook(R.string.weather_sleet, R.drawable.ic_weather_sleet)
        83 -> WeatherLook(R.string.weather_sleet_shower_light, R.drawable.ic_weather_sleet)
        84 -> WeatherLook(R.string.weather_sleet_shower, R.drawable.ic_weather_sleet)

        71 -> WeatherLook(R.string.weather_snow_light, R.drawable.ic_weather_snow)
        73 -> WeatherLook(R.string.weather_snow, R.drawable.ic_weather_snow)
        75 -> WeatherLook(R.string.weather_snow_heavy, R.drawable.ic_weather_snow)
        85 -> WeatherLook(R.string.weather_snow_shower_light, R.drawable.ic_weather_snow)
        86 -> WeatherLook(R.string.weather_snow_shower, R.drawable.ic_weather_snow)

        95 -> WeatherLook(R.string.weather_thunderstorm, R.drawable.ic_weather_thunderstorm)

        else -> null
    }

/** Der DWD nennt die Bewölkung in Prozent und teilt sie wie üblich in Achtel ein. */
private fun skyOf(
    cloudCover: Double,
    day: Boolean,
): WeatherLook {
    val clear = if (day) R.drawable.ic_weather_clear_day else R.drawable.ic_weather_clear_night
    val cloudy = if (day) R.drawable.ic_weather_cloudy_day else R.drawable.ic_weather_cloudy_night
    val eighths = cloudCover / 100 * 8
    return when {
        eighths < 1 -> WeatherLook(R.string.weather_clear, clear)
        eighths <= 4.5 -> WeatherLook(R.string.weather_fair, cloudy)
        eighths < 7 -> WeatherLook(R.string.weather_cloudy, cloudy)
        else -> WeatherLook(R.string.weather_overcast, R.drawable.ic_weather_overcast)
    }
}
