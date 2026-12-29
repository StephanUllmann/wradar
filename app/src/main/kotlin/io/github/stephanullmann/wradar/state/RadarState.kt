package io.github.stephanullmann.wradar.state

import io.github.stephanullmann.wradar.data.RadarArrival
import io.github.stephanullmann.wradar.data.RadarFrame
import io.github.stephanullmann.wradar.data.radarRange
import java.time.Duration
import java.time.Instant

/** Alles, was Zeitregler, Karte und Laderegeln über das Radar wissen müssen. */
data class RadarState(
    /** Die letzte Antwort des DWD. Ihr Lauf bestimmt den ganzen Zeitraum. */
    val arrival: RadarArrival? = null,
    /** Die Uhrzeit des DWD. Null, wenn sie nach einem Neustart des Geräts nicht mehr bekannt ist. */
    val now: Instant? = null,
    /** Bilder, die als Datei da sind. */
    val available: Set<RadarFrame> = emptySet(),
    /** Bilder, die sich zuletzt nicht laden ließen. */
    val failed: Set<RadarFrame> = emptySet(),
    val loading: Boolean = false,
    val refreshFailed: Boolean = false,
    /** Vom Nutzer oder von der Animation gewählt. Null oder ein Zeitpunkt außerhalb des Zeitraums folgt der neuesten Messung. */
    val chosenTime: Instant? = null,
    val playing: Boolean = false,
    /** Der Nutzer hat Regler oder Abspielknopf benutzt, seit die App sichtbar ist. */
    val used: Boolean = false,
) {
    val frames: List<RadarFrame> by lazy { arrival?.let { radarRange(it.run) }.orEmpty() }

    private val newest: RadarFrame? = arrival?.let { RadarFrame(it.run, it.run) }

    val position: RadarFrame? by lazy { frames.find { it.time == chosenTime } ?: newest }

    /** Neuere Messungen fehlen schon so lange, dass keines der Bilder mehr als aktuell gelten darf. */
    val outdated: Boolean = arrival != null && (now == null || now >= arrival.run + OUTDATED_AFTER)

    /** Eine Vorhersage, deren Zeitpunkt schon erreicht ist, gibt der DWD nicht mehr heraus. */
    private val obtainable by lazy { frames.filterNot { it.isForecast && now != null && it.time <= now } }

    /** Das Bild fehlt noch, ist aber unterwegs oder an der Reihe. */
    fun isAwaited(frame: RadarFrame) = loading && frame in obtainable && frame !in available && frame !in failed

    /** Wo nach Volumen abgerechnet wird, genügt das aktuelle Bild, bis der Nutzer andere Zeiten sehen will. */
    fun missing(metered: Boolean): Set<RadarFrame> {
        val wanted = if (metered && !used && !playing && position == newest) listOfNotNull(newest) else obtainable
        return wanted.toSet() - available
    }

    /**
     * Zuerst das gewählte Bild, dann in Abspielrichtung weiter. Was zuletzt nicht zu laden war, kommt ans Ende, damit
     * es die übrigen nicht aufhält.
     */
    fun nextToLoad(
        metered: Boolean,
        asked: Set<RadarFrame>,
    ): RadarFrame? {
        val start = frames.indexOf(position)
        return (missing(metered) - asked).minWithOrNull(
            compareBy({ it in failed }, { (frames.indexOf(it) - start).mod(frames.size) }),
        )
    }

    /** Das nächste Bild der Animation, nach dem letzten geht es von vorn los. */
    fun after(frame: RadarFrame): RadarFrame = frames.find { it.time > frame.time } ?: frames.first()

    companion object {
        /** Läuft alles normal, ist ein Bild höchstens gut 10 Minuten alt: bis zu 5 beim Erscheinen und 5 bis zum nächsten. */
        val OUTDATED_AFTER: Duration = Duration.ofMinutes(15)
    }
}
