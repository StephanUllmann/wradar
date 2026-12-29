package io.github.stephanullmann.wradar.state

import io.github.stephanullmann.wradar.data.Connection
import io.github.stephanullmann.wradar.data.MarkerStore
import io.github.stephanullmann.wradar.data.NewestMeasurement
import io.github.stephanullmann.wradar.data.RADAR_STEP
import io.github.stephanullmann.wradar.data.RadarCache
import io.github.stephanullmann.wradar.data.RadarFrame
import io.github.stephanullmann.wradar.data.RadarImageMissingException
import io.github.stephanullmann.wradar.data.RadarUnavailableException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration as KotlinDuration

/** Laderegeln, Cache und Animation, vom ViewModel bis zu den Dateien. Nur der DWD und die Zeit sind nachgebaut. */
@OptIn(ExperimentalCoroutinesApi::class)
class RadarLoaderTest {
    private val dispatcher = UnconfinedTestDispatcher().also { Dispatchers.setMain(it) }
    private val connection = MutableStateFlow(Connection.UNMETERED)
    private val directory = Files.createTempDirectory("radar").toFile()

    /** Die Uhr des DWD beim Start des Tests. */
    private val start = Instant.parse("2026-12-29T08:45:00Z")
    private val dwdTime get() = start.plusMillis(elapsedMillis())

    /** So lange nach seinem Zeitpunkt erscheint ein Lauf. In Wirklichkeit sind es knapp vier Minuten. */
    private var publishingDelay = Duration.ZERO
    private val newestRun get() = Instant.ofEpochSecond((dwdTime - publishingDelay).epochSecond / 300 * 300)

    private val requests = mutableListOf<RadarFrame>()
    private var running = 0
    private var maxRunning = 0

    private var latency: (RadarFrame) -> KotlinDuration = { 1.seconds }

    /** Null heißt: Der DWD antwortet mit dem Bild. */
    private var failure: (RadarFrame) -> IOException? = { null }

    private var viewModel = createViewModel()
    private val radar get() = viewModel.radar.value

    private fun elapsedMillis() = dispatcher.scheduler.currentTime

    /** Ein neues ViewModel mit demselben Ordner ist die App nach einem Neustart. */
    private fun createViewModel(bootCount: Int = 1) =
        MapViewModel(
            positions = emptyFlow(),
            connection = connection,
            internetValidated = MutableStateFlow(true),
            loadNewest = { _, known ->
                val run = newestRun
                val png = if (run == known) null else request(RadarFrame(run, run))
                if (png == null) delay(1.seconds)
                NewestMeasurement(run, dwdTime, png)
            },
            loadImage = ::request,
            radarCache = RadarCache(directory, bootCount, dispatcher),
            markerStore = MarkerStore(File(directory, "markers.txt"), dispatcher),
            nearestPlace = { null },
            loadForecast = { error("Ohne Markierung kein Wetter") },
            installMap = { true },
            recheckTiles = {},
            elapsedMillis = ::elapsedMillis,
        )

    private suspend fun request(frame: RadarFrame): ByteArray {
        requests += frame
        maxRunning = maxOf(maxRunning, ++running)
        try {
            delay(latency(frame))
        } finally {
            running--
        }
        failure(frame)?.let { throw it }
        return frame.toString().toByteArray()
    }

    @After
    fun cleanUp() {
        Dispatchers.resetMain()
        directory.deleteRecursively()
    }

    private fun runVisible(test: suspend TestScope.() -> Unit) =
        runTest(dispatcher) {
            show()
            test()
        }

    private fun TestScope.show(): Job = backgroundScope.launch { viewModel.observeDevice() }

    private fun chooseFrame(index: Int) = viewModel.onTimeChosen(radar.frames[index].time)

    private val positionIndex get() = radar.frames.indexOf(radar.position)

    /** Was seit dem letzten Aufruf angefragt wurde. */
    private fun newRequests() = requests.toList().also { requests.clear() }

    // Zeitraum und Laden je nach Netz

    @Test
    fun `without a volume charge the whole range loads on its own, the newest measurement first`() =
        runVisible {
            assertEquals("Vor der neuesten Messung lädt nichts anderes", listOf(RadarFrame(start, start)), requests)
            advanceTimeBy(30.seconds)
            assertEquals(37, requests.size)
            assertEquals(radar.frames.toSet(), requests.toSet())
            assertEquals(radar.frames.toSet(), radar.available)
            assertEquals(4, maxRunning)
            assertArrayEquals(radar.frames[36].toString().toByteArray(), viewModel.radarPng(radar.frames[36]))
        }

    @Test
    fun `with a volume charge only the newest measurement loads until the slider is used`() {
        connection.value = Connection.METERED
        runVisible {
            advanceTimeBy(6.minutes)
            assertEquals(listOf(start, start + RADAR_STEP).map { RadarFrame(it, it) }, newRequests())
            viewModel.onSliderGrabbed()
            advanceTimeBy(30.seconds)
            assertEquals("Die Messung von eben ist schon da", 35, requests.size)
            assertEquals(radar.frames.toSet(), radar.available)
        }
    }

    @Test
    fun `with a volume charge the play button loads the range as well`() {
        connection.value = Connection.METERED
        runVisible {
            advanceTimeBy(2.seconds)
            // Gleich wieder angehalten, der Regler steht also noch auf der neuesten Messung.
            repeat(2) { viewModel.onPlayPause() }
            advanceTimeBy(30.seconds)
            assertEquals(37, requests.size)
        }
    }

    @Test
    fun `with a volume charge the slider counts as unused again after leaving the app`() {
        connection.value = Connection.METERED
        runTest(dispatcher) {
            val visible = show()
            advanceTimeBy(2.seconds)
            viewModel.onSliderGrabbed()
            advanceTimeBy(30.seconds)
            visible.cancel()
            advanceTimeBy(10.minutes)
            newRequests()
            show()
            advanceTimeBy(30.seconds)
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun `with a volume charge a running animation gets its images after returning to the app`() {
        connection.value = Connection.METERED
        runTest(dispatcher) {
            // So langsam, dass die Animation in der Nachfrist nicht vom Fleck kommt.
            latency = { if (it.isForecast) 1.minutes else 1.seconds }
            val visible = show()
            advanceTimeBy(2.seconds)
            viewModel.onPlayPause()
            visible.cancel()
            advanceTimeBy(3.minutes)
            assertEquals(null, radar.chosenTime)
            assertFalse(radar.used)
            newRequests()
            show()
            assertEquals(4, requests.size)
        }
    }

    @Test
    fun `with a volume charge a chosen time loads again after returning to the app`() {
        connection.value = Connection.METERED
        runTest(dispatcher) {
            val visible = show()
            advanceTimeBy(2.seconds)
            chooseFrame(20)
            advanceTimeBy(30.seconds)
            val chosen = radar.position?.time
            visible.cancel()
            advanceTimeBy(5.minutes)
            assertFalse(radar.used)
            newRequests()
            show()
            advanceTimeBy(30.seconds)
            assertEquals(chosen, radar.position?.time)
            assertTrue(radar.position in radar.available)
            assertTrue(requests.size > 1)
        }
    }

    @Test
    fun `changing to a network with a volume charge stops the background loading`() =
        runVisible {
            advanceTimeBy(3500.milliseconds)
            connection.value = Connection.METERED
            val before = requests.size
            advanceTimeBy(1.minutes)
            assertEquals(before, requests.size)
            assertEquals("Abgebrochene Downloads laufen nicht weiter", 0, running)
        }

    @Test
    fun `the chosen image loads before all others`() {
        connection.value = Connection.METERED
        runVisible {
            advanceTimeBy(2.seconds)
            newRequests()
            chooseFrame(30)
            assertEquals(radar.frames.slice(30..33), requests)
        }
    }

    @Test
    fun `loads nothing while the app is not visible`() =
        runTest(dispatcher) {
            val visible = show()
            advanceTimeBy(3.seconds)
            visible.cancel()
            advanceTimeBy(3.seconds)
            newRequests()
            advanceTimeBy(1.hours)
            assertEquals(emptyList<RadarFrame>(), requests)
            assertEquals(0, running)
        }

    // Cache

    @Test
    fun `a new run loads the new measurement and all forecasts but no old measurement`() =
        runVisible {
            advanceTimeBy(1.minutes)
            newRequests()
            advanceTimeBy(5.minutes)
            val next = start + RADAR_STEP
            assertEquals(RadarFrame(next, next), requests.first())
            assertEquals(radar.frames.filter { it.run == next }.toSet(), requests.toSet())
            assertEquals(25, requests.size)
            assertEquals("Mit der Datei für den Zeitpunkt der letzten Antwort", 38, directory.list()?.size)
        }

    @Test
    fun `forecasts of the previous run disappear together with it`() =
        runVisible {
            advanceTimeBy(1.minutes)
            chooseFrame(20)
            advanceTimeBy(4.minutes + 2.seconds + 100.milliseconds)
            assertEquals(start + RADAR_STEP, radar.arrival?.run)
            assertTrue(radar.available.none { it.isForecast })
            assertFalse(radar.position in radar.available)
        }

    @Test
    fun `reopening within five minutes shows the saved images without any request`() =
        runTest(dispatcher) {
            val visible = show()
            advanceTimeBy(1.minutes)
            visible.cancel()
            advanceTimeBy(3.minutes)
            newRequests()

            viewModel = createViewModel()
            show()
            assertEquals(37, radar.available.size)
            assertFalse(radar.outdated)
            assertNotNull(viewModel.radarPng(radar.frames[36]))
            advanceTimeBy(1.minutes)
            assertEquals(emptyList<RadarFrame>(), requests)
            advanceTimeBy(5.seconds)
            assertEquals("Fünf Minuten nach der letzten Antwort", start + RADAR_STEP, requests.first().time)
        }

    @Test
    fun `saved images are recognised as outdated after reopening without a network`() =
        runTest(dispatcher) {
            val visible = show()
            advanceTimeBy(1.minutes)
            visible.cancel()
            connection.value = Connection.NONE

            viewModel = createViewModel()
            val second = show()
            assertFalse(radar.outdated)
            second.cancel()
            advanceTimeBy(14.minutes)

            viewModel = createViewModel()
            show()
            assertTrue(radar.outdated)
            assertEquals("Sie bleiben nutzbar", 37, radar.available.size)
            assertNotNull(viewModel.radarPng(radar.frames[0]))
        }

    @Test
    fun `after a restart of the device saved images count as outdated until the weather service answers`() =
        runTest(dispatcher) {
            val visible = show()
            advanceTimeBy(30.seconds)
            visible.cancel()
            newRequests()

            viewModel = createViewModel(bootCount = 2)
            val states = mutableListOf<RadarState>()
            backgroundScope.launch { viewModel.radar.collect { states += it } }
            show()
            assertTrue(radar.outdated)
            assertTrue(states.filter { it.position != null }.all { it.outdated })
            advanceTimeBy(2.seconds)
            assertFalse(radar.outdated)
            assertEquals("Nichts kommt doppelt", emptyList<RadarFrame>(), requests)
        }

    @Test
    fun `an emptied folder is filled again`() =
        runTest(dispatcher) {
            val visible = show()
            advanceTimeBy(1.minutes)
            visible.cancel()
            advanceTimeBy(10.seconds)
            newRequests()
            directory.listFiles()?.forEach { it.delete() }
            show()
            advanceTimeBy(30.seconds)
            assertEquals(37, requests.size)
            assertEquals(37, radar.available.size)
        }

    @Test
    fun `a folder emptied while the app is open is noticed at the first missing image`() =
        runVisible {
            advanceTimeBy(1.minutes)
            newRequests()
            directory.listFiles()?.forEach { it.delete() }
            assertEquals(null, viewModel.radarPng(radar.frames[5]))
            advanceTimeBy(30.seconds)
            assertEquals(37, requests.size)
            assertNotNull(viewModel.radarPng(radar.frames[5]))
        }

    @Test
    fun `a damaged image is replaced at once, but only once`() =
        runVisible {
            advanceTimeBy(1.minutes)
            newRequests()
            val damaged = radar.frames[5]
            viewModel.onRadarUnreadable(damaged)
            assertFalse(damaged in radar.available)
            assertTrue(radar.isAwaited(damaged))
            advanceTimeBy(2.seconds)
            assertEquals(listOf(damaged), newRequests())

            viewModel.onRadarUnreadable(damaged)
            assertFalse(radar.isAwaited(damaged))
            advanceTimeBy(2.minutes)
            assertEquals("Auch der Ersatz war unbrauchbar", emptyList<RadarFrame>(), requests)
        }

    @Test
    fun `reading a forecast of the previous run does not trigger a download`() =
        runVisible {
            advanceTimeBy(1.minutes)
            val old = radar.frames[20]
            advanceTimeBy(5.minutes)
            newRequests()
            repeat(2) { assertEquals(null, viewModel.radarPng(old)) }
            advanceTimeBy(1.minutes)
            assertEquals(emptyList<RadarFrame>(), requests)
            assertEquals(37, radar.available.size)
            // Es darf auch nicht als unbrauchbarer Ersatz zählen und andere Bilder aufhalten.
            viewModel.onRadarUnreadable(radar.frames[5])
            advanceTimeBy(2.seconds)
            assertEquals(37, radar.available.size)
        }

    // Fehler

    /** Wie viele Anfragen in jeder Minute begannen, die neueste Messung ausgenommen. */
    private suspend fun TestScope.imageRequestsPerMinute(minutes: Int): List<Int> =
        List(minutes) {
            newRequests()
            advanceTimeBy(1.minutes)
            newRequests().count { it.time != it.run || it.time != newestRun }
        }

    @Test
    fun `an overloaded server gets four requests and then rest for five minutes`() {
        failure = { if (it.time == newestRun) null else RadarUnavailableException("HTTP 503") }
        runVisible {
            // Nach der Pause fällt der nächste Versuch in die sechste Minute, hinter die nächste Messung.
            assertEquals(listOf(4, 0, 0, 0, 0, 4, 0, 0, 0, 0, 4), imageRequestsPerMinute(11))
            assertFalse("Das aktuelle Bild kommt ja an", radar.refreshFailed)
        }
    }

    @Test
    fun `a slow server gets rest for five minutes as well`() {
        failure = { if (it.time == newestRun) null else SocketTimeoutException() }
        runVisible { assertEquals(listOf(4, 0, 0, 0, 0, 4), imageRequestsPerMinute(6)) }
    }

    @Test
    fun `images without any answer are retried once after a minute and then every five minutes`() {
        failure = { if (it.time == newestRun) null else IOException() }
        runVisible { assertEquals(listOf(4, 4, 0, 0, 0, 0, 4, 0, 0, 0, 0, 4), imageRequestsPerMinute(12)) }
    }

    @Test
    fun `images get another early retry after a successful round`() {
        val noAnswer = { frame: RadarFrame -> if (frame.time == newestRun) null else IOException() }
        failure = noAnswer
        runVisible {
            advanceTimeBy(30.seconds)
            failure = { null }
            advanceTimeBy(2.minutes)
            assertEquals("Der frühe Versuch gelingt", 37, radar.available.size)

            failure = noAnswer
            advanceTimeBy(3.minutes)
            assertEquals("Die nächste Messung und vier Bilder ihres Laufs", 5, newRequests().count { it.run == newestRun })
            advanceTimeBy(1.minutes)
            assertEquals(4, requests.size)
        }
    }

    @Test
    fun `no more old images start when the next measurement is due`() {
        latency = { if (it.time == newestRun) 1.seconds else 60.seconds }
        runVisible {
            // Fünf Runden zu vier Bildern. Die letzte endet genau in dem Augenblick, in dem die nächste Messung fällig ist.
            advanceTimeBy(6.minutes)
            val next = start + RADAR_STEP
            assertEquals(RadarFrame(next, next), requests[1 + 5 * 4])
            assertEquals(next, radar.arrival?.run)
        }
    }

    @Test
    fun `nothing else is requested while the newest measurement cannot be loaded`() =
        runVisible {
            advanceTimeBy(1.minutes)
            chooseFrame(0)
            failure = { RadarUnavailableException("HTTP 503") }
            advanceTimeBy(4.minutes)
            newRequests()
            advanceTimeBy(1.minutes)
            assertTrue(radar.refreshFailed)
            assertEquals("Nur die neueste Messung", 1, newRequests().size)
            viewModel.onRadarUnreadable(radar.frames[3])
            advanceTimeBy(2.minutes)
            assertEquals(emptyList<RadarFrame>(), requests)
            failure = { null }
            advanceTimeBy(3.minutes)
            assertFalse(radar.refreshFailed)
            assertEquals(37, radar.available.size)
        }

    @Test
    fun `a failing image goes to the end and does not hold up the others`() {
        val broken = RadarFrame(start + RADAR_STEP, start)
        failure = { if (it == broken) IOException() else null }
        runVisible {
            advanceTimeBy(30.seconds)
            // Die drei gleichzeitig begonnenen Bilder kommen noch an, danach ist erst einmal Schluss.
            assertEquals(setOf(broken), radar.failed)
            assertEquals(5, newRequests().size)
            advanceTimeBy(1.minutes)
            assertEquals(broken, requests.last())
            assertEquals("Alle anderen sind da", 36, radar.available.size)
        }
    }

    @Test
    fun `the last forecasts of a run that is just being published are retried after a minute`() {
        val lastForecasts = start.plus(Duration.ofMinutes(110))
        failure = { if (it.time > lastForecasts) RadarImageMissingException(it) else null }
        runVisible {
            advanceTimeBy(30.seconds)
            assertEquals("Alle anderen sind da", 35, radar.available.size)
            assertEquals(2, radar.failed.size)
            newRequests()
            failure = { null }
            advanceTimeBy(1.minutes)
            assertEquals(2, requests.size)
            assertEquals(37, radar.available.size)
            assertEquals(emptySet<RadarFrame>(), radar.failed)
        }
    }

    @Test
    fun `a measurement that is missing for good is asked for only twice per run`() {
        val gap = RadarFrame(start - RADAR_STEP, start - RADAR_STEP)
        failure = { if (it == gap) RadarImageMissingException(it) else null }
        runVisible {
            advanceTimeBy(5.minutes - 1.seconds)
            assertEquals(2, newRequests().count { it == gap })
            advanceTimeBy(5.minutes)
            assertEquals(2, requests.count { it == gap })
            assertEquals("Der neue Lauf wartet nicht darauf", 24, radar.available.count { it.isForecast })
        }
    }

    @Test
    fun `a forecast whose time has come is neither requested nor awaited`() {
        // Der neueste Lauf ist beim Öffnen der App schon über fünf Minuten alt.
        publishingDelay = Duration.ofSeconds(1)
        runVisible {
            advanceTimeBy(30.seconds)
            val over = radar.frames[13]
            assertEquals(start, over.time)
            assertTrue(over.isForecast)
            assertFalse(over in requests)
            assertEquals(radar.frames.toSet() - over, radar.available)
            assertFalse(radar.copy(loading = true).isAwaited(over))
            newRequests()
            advanceTimeBy(4.minutes)
            assertEquals("Auch später fragt niemand danach", emptyList<RadarFrame>(), requests)
        }
    }

    @Test
    fun `a run without images does not cause a request for each of them`() {
        failure = { if (it.time == newestRun) null else RadarImageMissingException(it) }
        runVisible {
            advanceTimeBy(30.seconds)
            assertTrue("Es waren ${requests.size}", requests.size <= 1 + 7)
        }
    }

    @Test
    fun `a failing server stays paused while dragging, rotating, switching networks or returning to the app`() =
        runTest(dispatcher) {
            var visible = show()
            advanceTimeBy(2.seconds)
            // Ab hier versagt der DWD bei Bildern und später auch bei der nächsten Messung.
            failure = { RadarUnavailableException("HTTP 503") }
            advanceTimeBy(10.seconds)
            newRequests()

            // Ziehen am Regler, Drehen, Netzwechsel und Zurückkehren aus dem Hintergrund: keine neue Anfrage.
            chooseFrame(25)
            chooseFrame(5)
            visible.cancel()
            advanceTimeBy(1.seconds)
            visible = show()
            connection.value = Connection.METERED
            connection.value = Connection.UNMETERED
            visible.cancel()
            advanceTimeBy(30.seconds)
            visible = show()
            advanceTimeBy(30.seconds)
            assertEquals(emptyList<RadarFrame>(), requests)

            // Nach fünf Minuten schlägt auch die neue Messung fehl; Zurückkehren setzt diese Pause nicht zurück.
            advanceTimeBy(4.minutes)
            assertTrue(radar.refreshFailed)
            assertEquals(1, newRequests().size)
            visible.cancel()
            advanceTimeBy(1.minutes)
            visible = show()
            advanceTimeBy(1.minutes)
            assertEquals(emptyList<RadarFrame>(), requests)
        }

    @Test
    fun `cancelling a failing download round still pauses further requests`() =
        runTest(dispatcher) {
            var slow = true
            latency = {
                if (it.time == newestRun) {
                    1.seconds
                } else if (slow) {
                    slow = false
                    30.seconds
                } else {
                    1.seconds
                }
            }
            failure = { if (it.time == newestRun) null else RadarUnavailableException("HTTP 503") }
            val visible = show()
            // Drei Anfragen scheitern sofort mit 503, die vierte hängt noch.
            advanceTimeBy(5.seconds)
            assertEquals(5, newRequests().size)

            // Netzwechsel und Rückkehr aus dem Hintergrund brechen die Runde ab, ohne die Pause zu verlieren.
            connection.value = Connection.NONE
            connection.value = Connection.UNMETERED
            visible.cancel()
            advanceTimeBy(10.seconds)
            show()
            advanceTimeBy(1.minutes)
            assertEquals(emptyList<RadarFrame>(), requests)
        }

    // Regler

    @Test
    fun `the slider starts at the newest measurement and follows it`() =
        runVisible {
            advanceTimeBy(1.minutes)
            assertEquals(start, radar.position?.time)
            advanceTimeBy(5.minutes)
            assertEquals(start + RADAR_STEP, radar.position?.time)
        }

    @Test
    fun `a chosen time stays until it leaves the range`() =
        runVisible {
            advanceTimeBy(1.minutes)
            chooseFrame(1)
            val chosen = radar.position?.time
            advanceTimeBy(5.minutes)
            assertEquals(chosen, radar.position?.time)
            assertEquals(0, positionIndex)
            advanceTimeBy(5.minutes)
            assertEquals(radar.arrival?.run, radar.position?.time)
            advanceTimeBy(5.minutes)
            assertEquals("Danach folgt der Regler wieder", radar.arrival?.run, radar.position?.time)
        }

    @Test
    fun `going back to the newest measurement follows again`() =
        runVisible {
            advanceTimeBy(1.minutes)
            chooseFrame(20)
            chooseFrame(12)
            advanceTimeBy(5.minutes)
            assertEquals(radar.arrival?.run, radar.position?.time)
        }

    @Test
    fun `a chosen forecast becomes a measurement when its time has come`() =
        runVisible {
            advanceTimeBy(1.minutes)
            chooseFrame(13)
            assertTrue(checkNotNull(radar.position).isForecast)
            val chosen = radar.position?.time
            advanceTimeBy(5.minutes)
            assertEquals(chosen, radar.position?.time)
            assertFalse(checkNotNull(radar.position).isForecast)
        }

    @Test
    fun `the mark for now moves on with the clock of the weather service`() =
        runVisible {
            advanceTimeBy(4.minutes)
            val now = checkNotNull(radar.now)
            assertTrue(Duration.between(now, dwdTime) <= Duration.ofMinutes(1))
            assertTrue(now > start + Duration.ofMinutes(2))
        }

    // Animation

    @Test
    fun `the animation starts where the slider is and runs once through the range in ten seconds`() =
        runVisible {
            advanceTimeBy(1.minutes)
            val times = mutableListOf<Int>()
            backgroundScope.launch { viewModel.radar.collect { if (times.lastOrNull() != positionIndex) times += positionIndex } }
            viewModel.onPlayPause()
            advanceTimeBy(10.seconds)
            assertEquals((12..36) + (0..12), times)
        }

    @Test
    fun `touching the slider stops the animation`() =
        runVisible {
            advanceTimeBy(1.minutes)
            viewModel.onPlayPause()
            advanceTimeBy(1.seconds)
            viewModel.onSliderGrabbed()
            val stopped = positionIndex
            assertEquals(15, stopped)
            advanceTimeBy(5.seconds)
            assertFalse(radar.playing)
            assertEquals(stopped, positionIndex)
        }

    @Test
    fun `choosing a time stops the animation`() =
        runVisible {
            advanceTimeBy(1.minutes)
            viewModel.onPlayPause()
            advanceTimeBy(1.seconds)
            chooseFrame(3)
            advanceTimeBy(5.seconds)
            assertEquals(3, positionIndex)
        }

    @Test
    fun `position and animation survive rotating but not in the background`() =
        runTest(dispatcher) {
            val beforeRotation = show()
            advanceTimeBy(1.minutes)
            viewModel.onPlayPause()
            advanceTimeBy(1.seconds)
            beforeRotation.cancel()
            advanceTimeBy(1.seconds)
            val afterRotation = show()
            advanceTimeBy(1.seconds)
            assertEquals("Ohne Stocken weitergelaufen", 12 + 3_000 / 270, positionIndex)
            afterRotation.cancel()
            advanceTimeBy(3.seconds)
            val hidden = positionIndex
            advanceTimeBy(1.minutes)
            assertEquals(hidden, positionIndex)
        }

    @Test
    fun `the animation waits briefly for an image on its way`() {
        connection.value = Connection.METERED
        runVisible {
            advanceTimeBy(2.seconds)
            viewModel.onPlayPause()
            // Jedes Bild braucht eine Sekunde, die ersten vier kommen zusammen an.
            advanceTimeBy(900.milliseconds)
            assertEquals(12, positionIndex)
            advanceTimeBy(200.milliseconds)
            assertEquals(13, positionIndex)
        }
    }

    @Test
    fun `the animation skips an image that takes too long`() {
        val slow = RadarFrame(start + RADAR_STEP, start)
        latency = { if (it == slow) 1.minutes else 1.seconds }
        runVisible {
            advanceTimeBy(30.seconds)
            assertTrue(radar.isAwaited(slow))
            viewModel.onPlayPause()
            advanceTimeBy(2200.milliseconds)
            assertEquals(12, positionIndex)
            advanceTimeBy(100.milliseconds)
            assertEquals(14, positionIndex)
        }
    }

    @Test
    fun `the animation skips images that cannot be loaded and never shows a missing one`() {
        failure = { if (it.time in listOf(start + RADAR_STEP, start - RADAR_STEP)) RadarImageMissingException(it) else null }
        runVisible {
            advanceTimeBy(30.seconds)
            val states = mutableListOf<RadarState>()
            backgroundScope.launch { viewModel.radar.collect { states += it } }
            viewModel.onPlayPause()
            advanceTimeBy(10.seconds)
            assertTrue(states.all { it.position in it.available })
            assertEquals(35, states.map { it.position }.toSet().size)
        }
    }

    @Test
    fun `without a network the animation plays the saved images`() =
        runVisible {
            advanceTimeBy(5.seconds)
            connection.value = Connection.NONE
            val saved = radar.available
            assertTrue(saved.size in 5..30)
            val shown = mutableSetOf<RadarFrame?>()
            backgroundScope.launch { viewModel.radar.collect { shown += it.position } }
            viewModel.onPlayPause()
            advanceTimeBy(10.seconds)
            assertEquals(saved, shown)
        }

    @Test
    fun `an animation without a second image stays where it is`() {
        connection.value = Connection.METERED
        runVisible {
            advanceTimeBy(2.seconds)
            connection.value = Connection.NONE
            viewModel.onPlayPause()
            advanceTimeBy(10.seconds)
            assertEquals(12, positionIndex)
            assertTrue(radar.playing)
        }
    }
}
