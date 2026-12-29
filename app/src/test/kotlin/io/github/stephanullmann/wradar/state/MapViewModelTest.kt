package io.github.stephanullmann.wradar.state

import io.github.stephanullmann.wradar.data.Position
import io.github.stephanullmann.wradar.data.RadarImage
import io.github.stephanullmann.wradar.data.RadarUnavailableException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

@OptIn(ExperimentalCoroutinesApi::class)
class MapViewModelTest {
    private val berlin = Position(52.52, 13.40)
    private val potsdam = Position(52.40, 13.06)
    private val hamburg = Position(53.55, 9.99)

    private val positions = MutableSharedFlow<Position>()
    private val online = MutableStateFlow(true)

    /** Alle Wartezeiten laufen in Testzeit, siehe [advanceTimeBy]. */
    private val dispatcher = UnconfinedTestDispatcher().also { Dispatchers.setMain(it) }
    private val elapsedMillis = { dispatcher.scheduler.currentTime }

    /** Wann geladen wurde, seit Beginn des Tests. */
    private val loads = mutableListOf<Duration>()
    private var radarSource: suspend () -> RadarImage = { image() }
    private val viewModel =
        MapViewModel(
            positions,
            online,
            loadRadar = {
                loads += elapsedMillis().milliseconds
                radarSource()
            },
            elapsedMillis,
        )
    private val uiState get() = viewModel.uiState.value
    private val viewport get() = viewModel.uiState.value.viewport

    private fun image(age: Duration = Duration.ZERO) = RadarImage(Instant.EPOCH, age.toJavaDuration(), byteArrayOf())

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
            val first = uiState.radar
            assertNotNull(first)
            advanceTimeBy(11.minutes)
            assertEquals(listOf(0.minutes, 5.minutes, 10.minutes), loads)
            assertNotSame(first, uiState.radar)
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
            val image = image()
            download.complete(image)
            assertEquals(1, loads.size)
            assertSame(image, uiState.radar)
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
    fun `a repeated online message does not restart a running download`() =
        runTest(dispatcher) {
            // Anders als ein StateFlow gibt dieser Flow jede Meldung weiter, so wie NetworkRepository beim Start.
            val repeating = MutableSharedFlow<Boolean>()
            var started = 0
            val viewModel =
                MapViewModel(
                    positions,
                    repeating,
                    loadRadar = {
                        started++
                        awaitCancellation()
                    },
                    elapsedMillis,
                )
            backgroundScope.launch { viewModel.observeDevice() }
            repeating.emit(true)
            repeating.emit(true)
            assertEquals(1, started)
        }

    @Test
    fun `a missing answer is retried once after a minute and then every five minutes`() {
        radarSource = { throw IOException() }
        runObserving {
            assertTrue(uiState.radarFailed)
            assertEquals(null, uiState.radar)
            advanceTimeBy(12.minutes)
            assertEquals(listOf(0.minutes, 1.minutes, 6.minutes, 11.minutes), loads)
        }
    }

    @Test
    fun `an answer allows another early retry`() {
        radarSource = { throw IOException() }
        runObserving {
            radarSource = { image() }
            advanceTimeBy(2.minutes)
            assertFalse(uiState.radarFailed)
            radarSource = { throw IOException() }
            advanceTimeBy(6.minutes)
            assertEquals(listOf(0.minutes, 1.minutes, 6.minutes, 7.minutes), loads)
        }
    }

    @Test
    fun `an overloaded server is not asked again early`() {
        radarSource = { throw SocketTimeoutException() }
        runObserving {
            assertTrue(uiState.radarFailed)
            advanceTimeBy(6.minutes)
            assertEquals(listOf(0.minutes, 5.minutes), loads)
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
            val shown = uiState.radar
            radarSource = { throw IOException() }
            advanceTimeBy(15.minutes)
            assertFalse(uiState.radarOutdated)
            advanceTimeBy(1.milliseconds)
            assertTrue(uiState.radarOutdated)
            assertSame(shown, uiState.radar)

            radarSource = { image() }
            advanceTimeBy(1.minutes)
            assertFalse(uiState.radarOutdated)
        }

    @Test
    fun `an image that is already old when it arrives is outdated`() {
        radarSource = { image(age = 15.minutes) }
        // Kein Zustand dazwischen darf das alte Bild als aktuell zeigen.
        val states = mutableListOf<MapUiState>()
        runTest(dispatcher) {
            backgroundScope.launch { viewModel.uiState.collect { states += it } }
            backgroundScope.launch { viewModel.observeDevice() }
        }
        assertTrue(states.any { it.radar != null })
        assertTrue(states.filter { it.radar != null }.all { it.radarOutdated })
    }

    @Test
    fun `the time until an image is outdated ignores the clock and starts with its age on arrival`() {
        // Das Bild trägt absichtlich eine Uhrzeit, die zu keiner Uhr passt, siehe [image].
        radarSource = { image(age = 6.minutes) }
        runObserving {
            radarSource = { throw IOException() }
            advanceTimeBy(9.minutes)
            assertFalse(uiState.radarOutdated)
            advanceTimeBy(1.milliseconds)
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
