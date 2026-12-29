package io.github.stephanullmann.wradar.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class RadarFrameTest {
    private val newest = Instant.parse("2026-12-29T08:45:00Z")
    private val range = radarRange(newest)

    @Test
    fun `reaches from an hour back to two hours ahead in steps of five minutes`() {
        assertEquals(37, range.size)
        assertEquals(Instant.parse("2026-12-29T07:45:00Z"), range.first().time)
        assertEquals(Instant.parse("2026-12-29T10:45:00Z"), range.last().time)
        assertTrue(range.zipWithNext().all { (a, b) -> Duration.between(a.time, b.time) == Duration.ofMinutes(5) })
    }

    @Test
    fun `measurements have their own run and forecasts that of the newest measurement`() {
        val (forecasts, measurements) = range.partition { it.isForecast }
        assertEquals(13, measurements.size)
        assertTrue(measurements.all { it.run == it.time })
        assertEquals(newest, measurements.last().time)
        assertEquals(24, forecasts.size)
        assertTrue(forecasts.all { it.run == newest })
    }
}
