package io.github.stephanullmann.wradar.ui

import io.github.stephanullmann.wradar.data.RadarArrival
import io.github.stephanullmann.wradar.data.RadarFrame
import io.github.stephanullmann.wradar.data.radarRange
import io.github.stephanullmann.wradar.state.RadarState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ShownRadarTest {
    private val run = Instant.parse("2026-12-29T08:45:00Z")
    private val frames = radarRange(run)
    private val state =
        MutableStateFlow(RadarState(RadarArrival(run, run, 0), now = run, available = frames.toSet(), chosenTime = frames[0].time))

    /** Jedes „Bild“ ist hier sein eigener Zeitpunkt, so fällt jede Verwechslung auf. */
    private val shown = mutableListOf<Pair<RadarFrame?, RadarFrame?>>()

    private fun runShowing(test: suspend TestScope.() -> Unit) =
        runTest {
            backgroundScope.launch {
                state.showPositions(
                    read = {
                        delay(READ_MS)
                        it
                    },
                    show = { frame, image -> shown += frame to image },
                )
            }
            runCurrent()
            test()
        }

    @Test
    fun `time and image stay together while the slider moves faster than images can be read`() =
        runShowing {
            for (frame in frames) {
                state.update { it.copy(chosenTime = frame.time) }
                delay(READ_MS / 5)
            }
            // Höchstens ein angefangenes Bild ist noch vor dem letzten dran.
            delay(READ_MS * 2)
            runCurrent()
            assertTrue(shown.all { (frame, image) -> frame == image })
            assertEquals(frames.last(), shown.last().first)
            assertTrue("Auch unterwegs ist etwas zu sehen", shown.size > 5)
        }

    @Test
    fun `a time without an image clears the map at once`() =
        runShowing {
            delay(READ_MS)
            state.update { it.copy(available = it.available - frames[20], chosenTime = frames[20].time) }
            runCurrent()
            assertEquals(frames[20] to null, shown.last())
            state.update { it.copy(available = it.available + frames[20]) }
            delay(READ_MS)
            runCurrent()
            assertEquals(frames[20] to frames[20], shown.last())
        }

    @Test
    fun `a new run replaces the forecast of the same time`() =
        runShowing {
            state.update { it.copy(chosenTime = frames[20].time) }
            delay(READ_MS * 3)
            val next = frames.first { it.isForecast }.time
            state.update { it.copy(arrival = RadarArrival(next, next, 0), available = emptySet()) }
            runCurrent()
            assertEquals(RadarFrame(frames[20].time, run = next) to null, shown.last())
        }

    private companion object {
        const val READ_MS = 50L
    }
}
