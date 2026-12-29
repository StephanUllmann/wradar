package io.github.stephanullmann.wradar.state

import io.github.stephanullmann.wradar.data.Position
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MapViewModelTest {
    private val berlin = Position(52.52, 13.40)
    private val potsdam = Position(52.40, 13.06)
    private val hamburg = Position(53.55, 9.99)

    private val positions = MutableSharedFlow<Position>()
    private val online = MutableStateFlow(true)
    private val viewModel = MapViewModel(positions, online)
    private val viewport get() = viewModel.uiState.value.viewport

    private fun runObserving(test: suspend TestScope.() -> Unit) =
        runTest(UnconfinedTestDispatcher()) {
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
}
