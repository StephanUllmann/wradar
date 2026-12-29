package io.github.stephanullmann.wradar.state

import io.github.stephanullmann.wradar.data.Position
import java.time.Duration
import java.time.Instant
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private val NOON_2000 = Instant.parse("2000-01-01T12:00:00Z")

/** Zwischen Sonnenaufgang und -untergang zählt der obere Rand der Sonne, und die Luft hebt ihr Bild etwas an. */
private const val HORIZON = -0.833

/**
 * Ob die Sonne am Himmel steht. Das ist die übliche Näherung aus dem Astronomical Almanac: Sie berechnet, wo die Sonne
 * vor den Sternen steht, und wie weit sich die Erde gedreht hat. Der Fehler liegt bei etwa einer Minute.
 */
fun isDay(
    position: Position,
    time: Instant,
): Boolean {
    val days = Duration.between(NOON_2000, time).toMillis() / 86_400_000.0
    val anomaly = Math.toRadians(357.529 + 0.98560028 * days)
    val eclipticLongitude = Math.toRadians(280.459 + 0.98564736 * days + 1.915 * sin(anomaly) + 0.020 * sin(2 * anomaly))
    val axialTilt = Math.toRadians(23.439 - 0.00000036 * days)
    val rightAscension = atan2(cos(axialTilt) * sin(eclipticLongitude), cos(eclipticLongitude))
    val declination = asin(sin(axialTilt) * sin(eclipticLongitude))
    val hourAngle = Math.toRadians(280.46062 + 360.98564737 * days + position.longitude) - rightAscension
    val latitude = Math.toRadians(position.latitude)
    val sinOfAltitude = sin(latitude) * sin(declination) + cos(latitude) * cos(declination) * cos(hourAngle)
    return sinOfAltitude > sin(Math.toRadians(HORIZON))
}
