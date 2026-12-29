package io.github.stephanullmann.wradar.state

import io.github.stephanullmann.wradar.data.Connection
import io.github.stephanullmann.wradar.data.Forecast
import io.github.stephanullmann.wradar.data.ForecastHour
import io.github.stephanullmann.wradar.data.Marker
import io.github.stephanullmann.wradar.data.Position
import io.github.stephanullmann.wradar.data.RadarArrival
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/** Laderegeln und Anzeige mit simulierter Zeit. Nur der DWD und die Suche nach dem Ort sind nachgebaut. */
@OptIn(ExperimentalCoroutinesApi::class)
class WeatherLoaderTest {
    private val dispatcher = UnconfinedTestDispatcher()

    /** Die Uhr des DWD beim Start des Tests. */
    private val start = Instant.parse("2026-12-29T16:20:00Z")
    private val run = Instant.parse("2026-12-29T15:00:00Z")

    /** Der Breitengrad der Markierung steht hier für ihren Ort. In der Gärtnerei und am Teich ist es derselbe. */
    private val nursery = Marker("1", "Gärtnerei", Position(52.0, 13.0))
    private val pond = Marker("2", "Teich", Position(52.0, 13.01))
    private val hut = Marker("3", "Hütte", Position(48.0, 13.0))
    private val abroad = Marker("4", "Urlaub", Position(0.0, 0.0))

    private val selected = MutableStateFlow<Marker?>(null)
    private val connection = MutableStateFlow(Connection.METERED)
    private val state = MutableStateFlow(WeatherState(deviceTime = start))

    /** Wann welcher Ort angefragt wurde. */
    private val requests = mutableListOf<Pair<String, Duration>>()
    private var failure: IOException? = null
    private var radar = RadarState()

    private val loader =
        WeatherLoader(
            state,
            nearestPlace = { position ->
                position.latitude
                    .toInt()
                    .toString()
                    .takeIf { it != "0" }
            },
            loadForecast = { place ->
                requests += place to dispatcher.scheduler.currentTime.milliseconds
                delay(1.seconds)
                failure?.let { throw it }
                forecast(place)
            },
            elapsedMillis = { dispatcher.scheduler.currentTime },
        )

    /** Zu jeder Stunde ein anderer Wert: 52 °C am Ort 52 um 16 Uhr UTC, 53 °C um 17 Uhr und so weiter. */
    private fun forecast(place: String) =
        Forecast(run, List(60) { ForecastHour(run + (it + 1).hours.toJavaDuration(), place.toInt() + it, code = 3, cloudCover = 100.0) })

    private fun shown(marker: Marker) = state.value.shownFor(marker, radar)

    private fun values(celsius: Int) = MarkerWeather.Values(celsius, code = 3, cloudCover = 100.0, day = false)

    private fun runLoading(test: suspend TestScope.() -> Unit) =
        runTest(dispatcher) {
            backgroundScope.launch { loader.keepLoaded(selected, connection) }
            test()
        }

    @Test
    fun `loads at once, then every hour, and stops without a selection`() =
        runLoading {
            advanceTimeBy(10.minutes)
            assertEquals("Ohne Auswahl keine Anfrage", 0, requests.size)
            selected.value = nursery
            assertEquals(MarkerWeather.Loading, shown(nursery))
            advanceTimeBy(1.seconds + 1.milliseconds)
            assertEquals(values(52), shown(nursery))
            advanceTimeBy(3.hours)
            assertEquals(
                listOf("52" to 10.minutes, "52" to 70.minutes + 1.seconds, "52" to 130.minutes + 2.seconds),
                requests.take(3),
            )
            val before = requests.size
            selected.value = null
            advanceTimeBy(3.hours)
            assertEquals(before, requests.size)
        }

    @Test
    fun `selecting again within the hour shows the known weather without a request`() =
        runLoading {
            selected.value = nursery
            advanceTimeBy(59.minutes)
            selected.value = null
            selected.value = nursery
            assertEquals(values(52), shown(nursery))
            advanceTimeBy(1.minutes)
            assertEquals(1, requests.size)
            advanceTimeBy(1.minutes)
            assertEquals("Danach geht es im alten Takt weiter", 2, requests.size)
        }

    @Test
    fun `another marker never shows the weather of the previous one`() =
        runLoading {
            selected.value = nursery
            advanceTimeBy(5.seconds)
            // Die Oberfläche kann die neue Auswahl schon kennen, bevor der Ort gefunden ist.
            assertEquals(MarkerWeather.Loading, shown(hut))
            selected.value = hut
            assertEquals(MarkerWeather.Loading, shown(hut))
            advanceTimeBy(5.seconds)
            assertEquals(values(48), shown(hut))
        }

    @Test
    fun `changing the marker cancels the running request`() =
        runLoading {
            selected.value = nursery
            advanceTimeBy(500.milliseconds)
            selected.value = hut
            advanceTimeBy(600.milliseconds)
            assertEquals("Die Antwort für die Gärtnerei käme jetzt an", MarkerWeather.Loading, shown(hut))
            advanceTimeBy(500.milliseconds)
            assertEquals(values(48), shown(hut))
        }

    @Test
    fun `two markers with the same place need one download, even a running one`() =
        runLoading {
            selected.value = nursery
            advanceTimeBy(500.milliseconds)
            selected.value = pond
            assertEquals(MarkerWeather.Loading, shown(pond))
            advanceTimeBy(600.milliseconds)
            assertEquals(values(52), shown(pond))
            selected.value = nursery
            assertEquals(values(52), shown(nursery))
            assertEquals(1, requests.size)
        }

    @Test
    fun `without a place nearby there is no weather and no request`() =
        runLoading {
            selected.value = abroad
            advanceTimeBy(2.hours)
            assertEquals(MarkerWeather.NoPlace, shown(abroad))
            assertEquals(0, requests.size)
            selected.value = hut
            assertEquals(MarkerWeather.Loading, shown(hut))
        }

    @Test
    fun `after a failure it tries again once after a minute and then every hour`() =
        runLoading {
            failure = IOException()
            selected.value = nursery
            advanceTimeBy(2.seconds)
            assertEquals(MarkerWeather.Unavailable, shown(nursery))
            advanceTimeBy(2.hours)
            assertEquals(listOf(0.seconds, 61.seconds, 1.hours + 62.seconds), requests.map { it.second })
            failure = null
            advanceTimeBy(1.hours)
            assertEquals(values(52), shown(nursery))
        }

    @Test
    fun `selecting again after a failure loads again but at most once a minute`() =
        runLoading {
            failure = IOException()
            selected.value = nursery
            advanceTimeBy(10.minutes)
            assertEquals(2, requests.size)
            failure = null
            selected.value = null
            selected.value = nursery
            advanceTimeBy(2.seconds)
            assertEquals(values(52), shown(nursery))

            failure = IOException()
            repeat(20) {
                selected.value = hut
                advanceTimeBy(2.seconds)
                selected.value = null
            }
            assertEquals("40 Sekunden Tippen", 1, requests.count { it.first == "48" })
        }

    @Test
    fun `loads as soon as the network returns`() =
        runLoading {
            connection.value = Connection.NONE
            selected.value = nursery
            assertEquals(MarkerWeather.Unavailable, shown(nursery))
            advanceTimeBy(2.hours)
            assertEquals(0, requests.size)
            connection.value = Connection.UNMETERED
            advanceTimeBy(2.seconds)
            assertEquals(values(52), shown(nursery))
            connection.value = Connection.METERED
            advanceTimeBy(2.seconds)
            assertEquals("Ein anderes Netz ist kein Grund, neu zu laden", 1, requests.size)
        }

    @Test
    fun `switching between wifi and mobile keeps a running request and the error interval`() =
        runLoading {
            connection.value = Connection.UNMETERED
            selected.value = nursery
            advanceTimeBy(500.milliseconds)
            connection.value = Connection.METERED
            advanceTimeBy(600.milliseconds)
            assertEquals("Der laufende Download geht weiter", 1, requests.size)
            assertEquals(values(52), shown(nursery))

            failure = IOException()
            selected.value = hut
            advanceTimeBy(2.minutes)
            assertEquals("Erster Versuch und ein Wiederholungsversuch", 2, requests.count { it.first == "48" })
            connection.value = Connection.UNMETERED
            advanceTimeBy(5.minutes)
            assertEquals("Netzwechsel bricht die Stundenpause nicht ab", 2, requests.count { it.first == "48" })
        }

    @Test
    fun `a failed refresh keeps the forecast until 24 hours after its run`() =
        runLoading {
            selected.value = nursery
            advanceTimeBy(2.seconds)
            failure = IOException()
            advanceTimeBy(2.hours)

            fun shownAt(time: Instant) = state.value.copy(deviceTime = time).shownFor(nursery, radar)
            assertEquals(values(52 + 23).copy(day = true), shownAt(Instant.parse("2026-12-30T15:00:00Z")))
            assertEquals(MarkerWeather.Unavailable, shownAt(Instant.parse("2026-12-30T15:00:01Z")))
        }

    @Test
    fun `returning to the app does not load again within the hour`() =
        runTest(dispatcher) {
            selected.value = nursery
            val visible = launch { loader.keepLoaded(selected, connection) }
            advanceTimeBy(2.seconds)
            visible.cancel()
            advanceTimeBy(30.minutes)
            backgroundScope.launch { loader.keepLoaded(selected, connection) }
            assertEquals(values(52), shown(nursery))
            assertEquals(1, requests.size)
            advanceTimeBy(31.minutes)
            assertEquals(2, requests.size)
        }

    @Test
    fun `the weather follows the slider and not the clock of the device`() =
        runLoading {
            selected.value = nursery
            advanceTimeBy(2.seconds)
            state.value = state.value.copy(deviceTime = Instant.EPOCH)
            val measurement = Instant.parse("2026-12-29T17:20:00Z")
            radar = RadarState(RadarArrival(measurement, measurement, 0), now = measurement)
            assertEquals(values(53), shown(nursery))
            radar = radar.copy(chosenTime = measurement.plusSeconds(600))
            assertEquals(values(54), shown(nursery))
            radar = radar.copy(chosenTime = measurement.plusSeconds(7200))
            assertEquals(values(55), shown(nursery))
        }

    @Test
    fun `an hour without a temperature has no weather`() =
        runLoading {
            selected.value = nursery
            advanceTimeBy(2.seconds)
            val gap = Forecast(run, forecast("52").hours.map { it.copy(celsius = null) })
            state.value = state.value.copy(forecast = gap)
            assertEquals(MarkerWeather.Unavailable, shown(nursery))
        }
}
