package io.github.stephanullmann.wradar.state

import io.github.stephanullmann.wradar.data.Position
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SunTest {
    private val berlin = Position(52.52, 13.405)

    /** Die Uhrzeiten von Auf- und Untergang stammen aus veröffentlichten Tabellen, hier in UTC. */
    private fun assertChangesAt(
        time: String,
        position: Position,
        toDay: Boolean,
    ) {
        val moment = Instant.parse(time)
        val before = isDay(position, moment.minusSeconds(180))
        val after = isDay(position, moment.plusSeconds(180))
        assertTrue("$time: vorher $before, nachher $after", before == !toDay && after == toDay)
    }

    @Test
    fun `knows sunrise and sunset in winter and summer`() {
        assertChangesAt("2026-12-29T07:17:00Z", berlin, toDay = true)
        assertChangesAt("2026-12-29T15:00:00Z", berlin, toDay = false)
        assertChangesAt("2026-06-21T02:43:00Z", berlin, toDay = true)
        assertChangesAt("2026-06-21T19:33:00Z", berlin, toDay = false)
    }

    @Test
    fun `the sun rises earlier in the east`() {
        val moment = Instant.parse("2026-12-29T07:17:00Z").plusSeconds(300)
        assertTrue(isDay(berlin, moment))
        assertFalse(isDay(Position(52.52, 6.0), moment))
    }
}
