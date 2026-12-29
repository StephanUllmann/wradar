package io.github.stephanullmann.wradar.state

import io.github.stephanullmann.wradar.data.Connection
import io.github.stephanullmann.wradar.data.Forecast
import io.github.stephanullmann.wradar.data.ForecastHour
import io.github.stephanullmann.wradar.data.Marker
import io.github.stephanullmann.wradar.data.MarkerStore
import io.github.stephanullmann.wradar.data.NewestMeasurement
import io.github.stephanullmann.wradar.data.Position
import io.github.stephanullmann.wradar.data.RadarCache
import io.github.stephanullmann.wradar.data.RadarUnavailableException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds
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

    /** Nach Volumen abgerechnet, damit hier nur die neueste Messung lädt. Die übrigen Bilder prüft [RadarLoaderTest]. */
    private val connection = MutableStateFlow(Connection.METERED)
    private val internetValidated = MutableStateFlow(false)

    /** Alle Wartezeiten laufen in Testzeit, siehe [advanceTimeBy]. */
    private val dispatcher = UnconfinedTestDispatcher().also { Dispatchers.setMain(it) }
    private val elapsedMillis = { dispatcher.scheduler.currentTime }

    /** Wann geladen wurde, seit Beginn des Tests. */
    private val loads = mutableListOf<Duration>()
    private var radarSource: suspend () -> NewestMeasurement = { measurement() }
    private val directory = Files.createTempDirectory("radar").toFile()

    private val markerFile = File(directory, "markers.txt")
    private var markerStore = MarkerStore(markerFile, dispatcher)

    /** Das Einspielen der Karte läuft, bis ein Test das Ergebnis nennt. */
    private val installation = CompletableDeferred<Boolean>()
    private var rechecks = 0
    private var forecastLoads = 0
    private val viewModel: MapViewModel =
        createViewModel(connection) {
            loads += elapsedMillis().milliseconds
            radarSource()
        }
    private val radar: RadarState get() = viewModel.radar.value
    private val viewport get() = viewModel.uiState.value.viewport

    /** Jede neue Messung trägt absichtlich eine Uhrzeit, die zu keiner Uhr passt. */
    private fun measurement(age: Duration = Duration.ZERO): NewestMeasurement {
        val run = Instant.EPOCH.plusSeconds(loads.size * 300L)
        return NewestMeasurement(run, run + age.toJavaDuration(), byteArrayOf())
    }

    private fun createViewModel(
        connection: Flow<Connection>,
        loadNewest: suspend () -> NewestMeasurement,
    ) = MapViewModel(
        positions,
        connection,
        internetValidated,
        loadNewest = { _, _ -> loadNewest() },
        loadImage = {
            assertEquals("Nur die neueste Messung", radar.position, it)
            awaitCancellation()
        },
        radarCache = RadarCache(File(directory, "radar"), bootCount = 1, dispatcher),
        markerStore,
        nearestPlace = { "10384" },
        loadForecast = {
            forecastLoads++
            Forecast(Instant.EPOCH, listOf(ForecastHour(Instant.EPOCH, celsius = 5, code = 61, cloudCover = 100.0)))
        },
        installMap = { installation.await() },
        recheckTiles = { rechecks++ },
        elapsedMillis,
    )

    @After
    fun cleanUp() {
        Dispatchers.resetMain()
        directory.deleteRecursively()
    }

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
            connection.value = Connection.NONE
            assertFalse(viewModel.uiState.value.online)
            connection.value = Connection.METERED
            assertTrue(viewModel.uiState.value.online)
        }

    @Test
    fun `the map waits until the package is installed`() =
        runTest(dispatcher) {
            assertFalse(viewModel.uiState.value.mapReady)
            advanceTimeBy(29.seconds)
            assertFalse(viewModel.uiState.value.mapReady)
            installation.complete(true)
            assertTrue(viewModel.uiState.value.mapReady)
        }

    @Test
    fun `without the package the map comes from the network`() {
        installation.complete(false)
        assertTrue(viewModel.uiState.value.mapReady)
    }

    @Test
    fun `an installation that never ends does not hold up the map`() =
        runTest(dispatcher) {
            advanceTimeBy(30.seconds + 1.milliseconds)
            assertTrue(viewModel.uiState.value.mapReady)
            viewModel.onTileFailed()
            assertTrue(viewModel.uiState.value.mapFailed)
        }

    @Test
    fun `without the package a failing map server is reported until a tile arrives`() {
        installation.complete(false)
        viewModel.onTileFailed()
        assertTrue(viewModel.uiState.value.mapFailed)
        viewModel.onTileLoaded()
        assertFalse(viewModel.uiState.value.mapFailed)
    }

    @Test
    fun `with the package a failing map server is no problem`() {
        installation.complete(true)
        viewModel.onTileFailed()
        assertFalse(viewModel.uiState.value.mapFailed)
    }

    @Test
    fun `without a connection the map server is not to blame`() =
        runObserving {
            installation.complete(false)
            connection.value = Connection.NONE
            viewModel.onTileFailed()
            connection.value = Connection.METERED
            assertFalse(viewModel.uiState.value.mapFailed)
        }

    @Test
    fun `old tiles are rechecked only when the internet is really reachable`() =
        runTest(dispatcher) {
            val visible = launch { viewModel.observeDevice() }
            assertEquals("Ein WLAN mit Anmeldeseite genügt nicht", 0, rechecks)
            assertEquals("Das Radar wartet darauf nicht", 1, loads.size)
            internetValidated.value = true
            assertEquals(1, rechecks)
            visible.cancel()
            launch { viewModel.observeDevice() }.cancel()
            assertEquals(2, rechecks)
        }

    @Test
    fun `loads the radar at once and then every five minutes`() =
        runObserving {
            val first = radar.position
            assertNotNull(first)
            advanceTimeBy(11.minutes)
            assertEquals(listOf(0.minutes, 5.minutes, 10.minutes), loads)
            assertNotEquals(first, radar.position)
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
            val download = CompletableDeferred<NewestMeasurement>()
            radarSource = { download.await() }
            val beforeRotation = launch { viewModel.observeDevice() }
            beforeRotation.cancel()
            advanceTimeBy(1.seconds)
            backgroundScope.launch { viewModel.observeDevice() }
            val measurement = measurement()
            download.complete(measurement)
            assertEquals(1, loads.size)
            assertEquals(measurement.run, radar.position?.time)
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
            val repeating = MutableSharedFlow<Connection>()
            var started = 0
            val viewModel =
                createViewModel(repeating) {
                    started++
                    awaitCancellation()
                }
            backgroundScope.launch { viewModel.observeDevice() }
            repeating.emit(Connection.METERED)
            repeating.emit(Connection.METERED)
            assertEquals(1, started)
        }

    @Test
    fun `a missing answer is retried once after a minute and then every five minutes`() {
        radarSource = { throw IOException() }
        runObserving {
            assertTrue(radar.refreshFailed)
            assertEquals(null, radar.position)
            advanceTimeBy(12.minutes)
            assertEquals(listOf(0.minutes, 1.minutes, 6.minutes, 11.minutes), loads)
        }
    }

    @Test
    fun `an answer allows another early retry`() {
        radarSource = { throw IOException() }
        runObserving {
            radarSource = { measurement() }
            advanceTimeBy(2.minutes)
            assertFalse(radar.refreshFailed)
            radarSource = { throw IOException() }
            advanceTimeBy(6.minutes)
            assertEquals(listOf(0.minutes, 1.minutes, 6.minutes, 7.minutes), loads)
        }
    }

    @Test
    fun `an overloaded server is not asked again early`() {
        radarSource = { throw SocketTimeoutException() }
        runObserving {
            assertTrue(radar.refreshFailed)
            advanceTimeBy(6.minutes)
            assertEquals(listOf(0.minutes, 5.minutes), loads)
        }
    }

    @Test
    fun `a refusal by the server is reported and respects the interval`() {
        radarSource = { throw RadarUnavailableException("HTTP 503") }
        runObserving {
            assertTrue(radar.refreshFailed)
            advanceTimeBy(5.minutes)
            assertEquals(1, loads.size)
            advanceTimeBy(1.milliseconds)
            assertEquals(2, loads.size)
        }
    }

    @Test
    fun `an image without successor stays visible but becomes outdated after fifteen minutes`() =
        runObserving {
            val shown = radar.position
            radarSource = { throw IOException() }
            advanceTimeBy(15.minutes)
            assertFalse(radar.outdated)
            advanceTimeBy(1.milliseconds)
            assertTrue(radar.outdated)
            assertEquals(shown, radar.position)

            radarSource = { measurement() }
            advanceTimeBy(1.minutes)
            assertFalse(radar.outdated)
        }

    @Test
    fun `an image that is already old when it arrives is outdated`() {
        radarSource = { measurement(age = 15.minutes) }
        // Kein Zustand dazwischen darf das alte Bild als aktuell zeigen.
        val states = mutableListOf<RadarState>()
        runTest(dispatcher) {
            backgroundScope.launch { viewModel.radar.collect { states += it } }
            backgroundScope.launch { viewModel.observeDevice() }
        }
        assertTrue(states.any { it.position != null })
        assertTrue(states.filter { it.position != null }.all { it.outdated })
    }

    @Test
    fun `the time until an image is outdated ignores the clock and starts with its age on arrival`() {
        radarSource = { measurement(age = 6.minutes) }
        runObserving {
            radarSource = { throw IOException() }
            advanceTimeBy(9.minutes)
            assertFalse(radar.outdated)
            advanceTimeBy(1.milliseconds)
            assertTrue(radar.outdated)
        }
    }

    @Test
    fun `an image becomes outdated on time although the clock of the weather service has fractions of milliseconds`() {
        radarSource = { measurement(age = 6.minutes + 700.microseconds) }
        runObserving {
            radarSource = { throw IOException() }
            advanceTimeBy(9.minutes + 1.milliseconds)
            assertTrue(radar.outdated)
        }
    }

    @Test
    fun `an old image is outdated on return even without a connection`() =
        runTest(dispatcher) {
            val visible = launch { viewModel.observeDevice() }
            visible.cancel()
            connection.value = Connection.NONE
            advanceTimeBy(60.minutes)
            backgroundScope.launch { viewModel.observeDevice() }
            assertTrue(radar.outdated)
            assertEquals(1, loads.size)
        }

    @Test
    fun `waits for a connection before loading`() {
        connection.value = Connection.NONE
        runObserving {
            assertEquals(0, loads.size)
            connection.value = Connection.METERED
            assertEquals(1, loads.size)
        }
    }

    @Test
    fun `an unreadable image is taken off the map and loaded again`() =
        runObserving {
            val unreadable = checkNotNull(radar.position)
            assertTrue(unreadable in radar.available)
            viewModel.onRadarUnreadable(unreadable)
            assertFalse(unreadable in radar.available)
            assertTrue(radar.isAwaited(unreadable))
        }

    private val markers get() = viewModel.markers.value
    private val names get() = markers.markers.map { it.name }

    private fun addMarker(
        name: String,
        position: Position = berlin,
    ) {
        viewModel.onMapLongPressed(position)
        viewModel.onNameConfirmed(name)
    }

    /** Dasselbe wie ein Neustart der App. */
    private fun storedNames() =
        createViewModel(connection) { awaitCancellation() }.let {
            it.markers.value.markers
                .map(Marker::name)
        }

    @Test
    fun `a long press and a name set a marker`() {
        viewModel.onMapLongPressed(hamburg)
        assertEquals(MarkerDialog.New(hamburg), markers.dialog)
        assertEquals(emptyList<Marker>(), markers.markers)
        viewModel.onNameConfirmed("  Gärtnerei\nGroß ")
        assertNull(markers.dialog)
        assertEquals("Gärtnerei Groß" to hamburg, markers.markers.single().run { name to position })
        assertEquals(listOf("Gärtnerei Groß"), storedNames())
    }

    @Test
    fun `a blank name is not saved and keeps the dialog open`() {
        for (blank in listOf("", "   ", "\u00A0\t\n", "\u0085", "\u0085 \n\u0085")) {
            viewModel.onMapLongPressed(berlin)
            viewModel.onNameConfirmed(blank)
            assertEquals(MarkerDialog.New(berlin), markers.dialog)
        }
        assertFalse(markerFile.exists())
    }

    @Test
    fun `a pasted line break cannot erase existing markers on restart`() {
        addMarker("Zuhause")
        addMarker("\u0085")
        assertEquals(MarkerDialog.New(berlin), markers.dialog)
        viewModel.onNameConfirmed("\u0085Gärtnerei\u0085Groß\u0085")
        assertEquals(listOf("Zuhause", "Gärtnerei Groß"), storedNames())
    }

    @Test
    fun `cancelling a dialog changes nothing`() {
        viewModel.onMapLongPressed(berlin)
        viewModel.onDialogDismissed()
        viewModel.onNameConfirmed("Garten")
        viewModel.onDeleteConfirmed()
        assertEquals(MarkerState(), markers)
        assertFalse(markerFile.exists())
    }

    @Test
    fun `selects a marker and lets go of it`() {
        addMarker("Zuhause")
        addMarker("Garten", potsdam)
        val garden = markers.markers.last()
        viewModel.onMapTapped(garden.id)
        assertEquals(garden, markers.selected)
        viewModel.onMapTapped(null)
        assertNull(markers.selected)
    }

    @Test
    fun `the selected marker gets its weather and rotating or renaming does not load it again`() =
        runTest(dispatcher) {
            addMarker("Gärtnerei")
            val beforeRotation = launch { viewModel.observeDevice() }
            assertEquals(0, forecastLoads)
            val marker = markers.markers.single()
            viewModel.onMapTapped(marker.id)
            val weather = viewModel.weather.value.shownFor(marker, radar)
            assertEquals(5, (weather as MarkerWeather.Values).celsius)
            beforeRotation.cancel()
            backgroundScope.launch { viewModel.observeDevice() }
            viewModel.onRename(marker)
            viewModel.onNameConfirmed("Garten")
            assertEquals(weather, viewModel.weather.value.shownFor(marker, radar))
            assertEquals(1, forecastLoads)
        }

    @Test
    fun `renames only the chosen marker and keeps it selected`() {
        addMarker("Zuhause")
        addMarker("Garten", potsdam)
        val garden = markers.markers.last()
        viewModel.onMapTapped(garden.id)
        viewModel.onRename(garden)
        viewModel.onNameConfirmed("Schrebergarten")
        assertEquals(garden.copy(name = "Schrebergarten"), markers.selected)
        assertEquals(listOf("Zuhause", "Schrebergarten"), names)
        assertEquals(listOf("Zuhause", "Schrebergarten"), storedNames())
    }

    @Test
    fun `deletes only after the question`() {
        addMarker("Zuhause")
        addMarker("Garten", potsdam)
        val home = markers.markers.first()
        viewModel.onMapTapped(home.id)
        viewModel.onDelete(home)
        assertEquals(listOf("Zuhause", "Garten"), names)
        viewModel.onDeleteConfirmed()
        assertNull(markers.selected)
        assertEquals(listOf("Garten"), names)
        assertEquals(listOf("Garten"), storedNames())
    }

    @Test
    fun `a failed save is reported and not shown as saved`() {
        addMarker("Zuhause")
        val home = markers.markers.single()
        val obstacle = File(directory, "markers.txt.tmp").apply { mkdir() }
        addMarker("Garten")
        assertTrue(markers.saveFailed)
        assertEquals(listOf("Zuhause"), names)
        viewModel.onSaveFailureShown()
        viewModel.onDelete(home)
        viewModel.onDeleteConfirmed()
        assertTrue(markers.saveFailed)
        assertEquals(listOf("Zuhause"), names)
        obstacle.delete()
        assertEquals(listOf("Zuhause"), storedNames())
    }

    @Test
    fun `a read failure during a rename keeps every marker and reports a failed save`() {
        addMarker("Zuhause")
        addMarker("Garten", potsdam)
        val home = markers.markers.first()
        viewModel.onMapTapped(home.id)
        viewModel.onRename(home)
        markerFile.writeText("Unsinn")
        viewModel.onNameConfirmed("Wohnung")
        assertTrue(markers.saveFailed)
        assertEquals(listOf("Zuhause", "Garten"), names)
        assertEquals(home, markers.selected)
        assertEquals("Unsinn", markerFile.readText())
    }

    @Test
    fun `says that the markers are unreadable until a new one is saved`() {
        markerFile.writeText("Unsinn")
        val restarted = createViewModel(connection) { awaitCancellation() }
        assertTrue(restarted.markers.value.unreadable)
        restarted.onMapLongPressed(berlin)
        restarted.onNameConfirmed("Garten")
        assertFalse(restarted.markers.value.unreadable)
        assertEquals(listOf("Garten"), storedNames())
    }

    @Test
    fun `a file that is readable again keeps its markers`() {
        addMarker("Zuhause")
        val intact = markerFile.readText()
        markerFile.writeText("Unsinn")
        val restarted = createViewModel(connection) { awaitCancellation() }
        markerFile.writeText(intact)
        restarted.onMapLongPressed(berlin)
        restarted.onNameConfirmed("Garten")
        assertEquals(
            listOf("Zuhause", "Garten"),
            restarted.markers.value.markers
                .map { it.name },
        )
        assertEquals(listOf("Zuhause", "Garten"), storedNames())
    }

    /** Hier wartet jeder Zugriff auf die Datei, bis der Test ihn mit runCurrent() laufen lässt. */
    @Test
    fun `a change before the first read and a second right after lose nothing`() =
        runTest(dispatcher) {
            addMarker("Zuhause")
            markerStore = MarkerStore(markerFile, StandardTestDispatcher(testScheduler))
            val restarted = createViewModel(connection) { awaitCancellation() }
            for (name in listOf("Garten", "Büro")) {
                restarted.onMapLongPressed(potsdam)
                restarted.onNameConfirmed(name)
            }
            assertEquals(emptyList<Marker>(), restarted.markers.value.markers)
            runCurrent()
            val expected = listOf("Zuhause", "Garten", "Büro")
            assertEquals(
                expected,
                restarted.markers.value.markers
                    .map { it.name },
            )
            assertEquals(expected, MarkerStore(markerFile, dispatcher).read().map { it.name })
        }
}
