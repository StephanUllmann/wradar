package io.github.stephanullmann.wradar.state

import io.github.stephanullmann.wradar.data.Position
import io.github.stephanullmann.wradar.data.RadarImage
import io.github.stephanullmann.wradar.data.RadarUnavailableException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.time.InstantSource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class MapViewModelTest {
    private val berlin = Position(52.52, 13.40)
    private val potsdam = Position(52.40, 13.06)
    private val hamburg = Position(53.55, 9.99)

    private val positions = MutableSharedFlow<Position>()
    private val online = MutableStateFlow(true)

    /** Uhr und Wartezeiten laufen in Testzeit, siehe [advanceTimeBy]. */
    private val dispatcher = UnconfinedTestDispatcher().also { Dispatchers.setMain(it) }
    private val start = Instant.parse("2026-12-29T08:47:00Z")
    private var clockOffset = Duration.ZERO
    private val clock =
        InstantSource {
            start.plusMillis(dispatcher.scheduler.currentTime + clockOffset.inWholeMilliseconds)
        }

    private val loads = mutableListOf<Instant>()
    private var radarSource: suspend (Instant) -> RadarImage = { image(it) }
    private val viewModel =
        MapViewModel(
            positions,
            online,
            loadRadar = {
                loads += it
                radarSource(it)
            },
            clock,
        )
    private val uiState get() = viewModel.uiState.value
    private val viewport get() = viewModel.uiState.value.viewport

    private fun image(time: Instant) = RadarImage(time, byteArrayOf())

    @After
    fun resetMain() = Dispatchers.resetMain()

    private fun runObserving(test: suspend TestScope.() -> Unit) =
        runTest(dispatcher) {
            backgroundScope.launch { viewModel.observeDevice() }
            test()
        }

    @Test
    fun `shows Germany without a position`() =
        runObserving {
            assertEquals(Viewport.Germany, viewport)
        }

    @Test
    fun `follows every new position`() =
        runObserving {
            positions.emit(berlin)
            assertEquals(Viewport.Around(berlin), viewport)
            positions.emit(potsdam)
            assertEquals(Viewport.Around(potsdam), viewport)
        }

    @Test
    fun `stops following as soon as the user moves the map`() =
        runObserving {
            positions.emit(berlin)
            viewModel.onUserMoveStarted(berlin, zoom = 7.6)
            positions.emit(potsdam)
            viewModel.onCameraIdle(hamburg, zoom = 9.0)
            positions.emit(berlin)
            assertEquals(Viewport.Chosen(hamburg, 9.0), viewport)
        }

    @Test
    fun `a first position does not move a map the user already moved`() =
        runObserving {
            viewModel.onUserMoveStarted(hamburg, zoom = 9.0)
            positions.emit(berlin)
            assertEquals(Viewport.Chosen(hamburg, 9.0), viewport)
        }

    @Test
    fun `keeps following when the app itself moved the map`() =
        runObserving {
            positions.emit(berlin)
            viewModel.onCameraIdle(berlin, zoom = 7.6)
            positions.emit(potsdam)
            assertEquals(Viewport.Around(potsdam), viewport)
        }

    @Test
    fun `the location button returns to the newest position and follows again`() =
        runObserving {
            positions.emit(berlin)
            viewModel.onUserMoveStarted(hamburg, zoom = 9.0)
            positions.emit(potsdam)

            assertTrue(viewModel.followLocation())
            assertEquals(Viewport.Around(potsdam), viewport)
            // Der Schwung der letzten Geste kommt erst nach dem Tippen zur Ruhe.
            viewModel.onCameraIdle(hamburg, zoom = 9.0)
            positions.emit(berlin)
            assertEquals(Viewport.Around(berlin), viewport)
        }

    @Test
    fun `the location button shows Germany until a position arrives`() =
        runObserving {
            viewModel.onUserMoveStarted(hamburg, zoom = 9.0)
            assertFalse(viewModel.followLocation())
            assertEquals(Viewport.Germany, viewport)
            positions.emit(berlin)
            assertEquals(Viewport.Around(berlin), viewport)
        }

    @Test
    fun `reports a lost and restored connection`() =
        runObserving {
            online.value = false
            assertFalse(viewModel.uiState.value.online)
            online.value = true
            assertTrue(viewModel.uiState.value.online)
        }

    @Test
    fun `a map that loads after a failure clears the problem`() {
        viewModel.onMapFailed()
        assertTrue(viewModel.uiState.value.mapFailed)
        viewModel.onMapLoaded()
        assertFalse(viewModel.uiState.value.mapFailed)
    }

    @Test
    fun `loads the radar at once and then every five minutes`() =
        runObserving {
            assertEquals(listOf(start), loads)
            assertEquals(start, uiState.radar?.time)
            advanceTimeBy(5.minutes)
            assertEquals(1, loads.size)
            advanceTimeBy(1.milliseconds)
            assertEquals(listOf(start, start.plusSeconds(300)), loads)
            assertEquals(start.plusSeconds(300), uiState.radar?.time)
        }

    @Test
    fun `rotating keeps the image and the interval`() =
        runTest(dispatcher) {
            val beforeRotation = launch { viewModel.observeDevice() }
            advanceTimeBy(2.minutes)
            beforeRotation.cancel()
            advanceTimeBy(1.seconds)
            backgroundScope.launch { viewModel.observeDevice() }
            advanceTimeBy(1.minutes)
            assertEquals(1, loads.size)
            advanceTimeBy(1.minutes)
            assertEquals(1, loads.size)
            advanceTimeBy(1.minutes)
            assertEquals(2, loads.size)
        }

    @Test
    fun `rotating does not restart a running download`() =
        runTest(dispatcher) {
            val download = CompletableDeferred<RadarImage>()
            radarSource = { download.await() }
            val beforeRotation = launch { viewModel.observeDevice() }
            beforeRotation.cancel()
            advanceTimeBy(1.seconds)
            backgroundScope.launch { viewModel.observeDevice() }
            download.complete(image(start))
            assertEquals(1, loads.size)
            assertEquals(start, uiState.radar?.time)
        }

    @Test
    fun `loads nothing in the background and catches up on return`() =
        runTest(dispatcher) {
            val visible = launch { viewModel.observeDevice() }
            visible.cancel()
            advanceTimeBy(60.minutes)
            assertEquals(1, loads.size)
            backgroundScope.launch { viewModel.observeDevice() }
            assertEquals(2, loads.size)
        }

    @Test
    fun `returning within five minutes does not load again`() =
        runTest(dispatcher) {
            val visible = launch { viewModel.observeDevice() }
            visible.cancel()
            advanceTimeBy(4.minutes)
            backgroundScope.launch { viewModel.observeDevice() }
            assertEquals(1, loads.size)
        }

    @Test
    fun `a clock that was set back does not stop the updates`() =
        runTest(dispatcher) {
            val visible = launch { viewModel.observeDevice() }
            visible.cancel()
            advanceTimeBy(1.minutes)
            clockOffset = (-600).minutes
            backgroundScope.launch { viewModel.observeDevice() }
            advanceTimeBy(5.minutes + 1.milliseconds)
            assertEquals(2, loads.size)
        }

    @Test
    fun `a missing answer is reported and retried after a minute`() {
        radarSource = { throw IOException() }
        runObserving {
            assertTrue(uiState.radarFailed)
            assertEquals(null, uiState.radar)
            radarSource = { image(it) }
            advanceTimeBy(1.minutes + 1.milliseconds)
            assertEquals(2, loads.size)
            assertFalse(uiState.radarFailed)
        }
    }

    @Test
    fun `a refusal by the server is reported and respects the interval`() {
        radarSource = { throw RadarUnavailableException("HTTP 503") }
        runObserving {
            assertTrue(uiState.radarFailed)
            advanceTimeBy(5.minutes)
            assertEquals(1, loads.size)
            advanceTimeBy(1.milliseconds)
            assertEquals(2, loads.size)
        }
    }

    @Test
    fun `an image without successor stays visible but becomes outdated after fifteen minutes`() =
        runObserving {
            radarSource = { throw IOException() }
            advanceTimeBy(15.minutes)
            assertFalse(uiState.radarOutdated)
            advanceTimeBy(1.milliseconds)
            assertTrue(uiState.radarOutdated)
            assertEquals(start, uiState.radar?.time)

            radarSource = { image(it) }
            advanceTimeBy(1.minutes)
            assertFalse(uiState.radarOutdated)
        }

    @Test
    fun `an image that is already old when it arrives is outdated`() {
        radarSource = { image(it.minusSeconds(20 * 60)) }
        runObserving {
            assertTrue(uiState.radarOutdated)
        }
    }

    @Test
    fun `an old image is outdated on return even without a connection`() =
        runTest(dispatcher) {
            val visible = launch { viewModel.observeDevice() }
            visible.cancel()
            online.value = false
            advanceTimeBy(60.minutes)
            backgroundScope.launch { viewModel.observeDevice() }
            assertTrue(uiState.radarOutdated)
            assertEquals(1, loads.size)
        }

    @Test
    fun `waits for a connection before loading`() {
        online.value = false
        runObserving {
            assertEquals(0, loads.size)
            online.value = true
            assertEquals(1, loads.size)
        }
    }

    @Test
    fun `an unreadable image shows no time`() =
        runObserving {
            viewModel.onRadarUnreadable()
            assertEquals(null, uiState.radar)
            assertTrue(uiState.radarFailed)
        }
}
