package io.github.stephanullmann.wradar.data

import java.time.Duration
import java.time.Instant

/** Ein Bild des Zeitreglers. Bei einer Messung ist [time] gleich [run], bei einer Vorhersage liegt [time] danach. */
data class RadarFrame(
    val time: Instant,
    val run: Instant,
) {
    val isForecast get() = time > run
}

/** Der Abstand der Bilder und zugleich der Läufe des DWD. */
val RADAR_STEP: Duration = Duration.ofMinutes(5)

private const val STEPS_BACK = 12L
private const val STEPS_AHEAD = 24L

/** Von einer Stunde vor der neuesten Messung bis zum Ende der Vorhersage, die alle aus dem Lauf [newest] stammt. */
fun radarRange(newest: Instant): List<RadarFrame> =
    (-STEPS_BACK..STEPS_AHEAD).map {
        val time = newest + RADAR_STEP.multipliedBy(it)
        RadarFrame(time, run = minOf(time, newest))
    }
