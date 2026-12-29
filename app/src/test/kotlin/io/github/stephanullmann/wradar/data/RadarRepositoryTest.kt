package io.github.stephanullmann.wradar.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CountDownLatch

class RadarRepositoryTest {
    private val now = Instant.parse("2026-12-29T08:47:05Z")
    private val png = byteArrayOf(1, 2, 3)
    private val requests = mutableListOf<String>()

    private fun answer(
        body: ByteArray,
        type: String = "image/png",
        status: Int = 200,
        warning: String? = null,
        serverTime: Instant? = now,
    ): (URL) -> HttpURLConnection =
        {
            object : FakeConnection(it) {
                override fun getResponseCode() = status

                override fun getContentType() = type

                override fun getDate() = serverTime?.toEpochMilli() ?: 0

                override fun getHeaderField(name: String) = warning.takeIf { name == "Warning" }

                override fun getInputStream() = body.inputStream()
            }
        }

    private fun xml(
        code: String,
        serverTime: Instant? = now,
    ) = answer(
        """<ServiceExceptionReport version="1.3.0"><ServiceException code="$code"/></ServiceExceptionReport>"""
            .toByteArray(),
        type = "text/xml;charset=UTF-8",
        serverTime = serverTime,
    )

    private fun load(
        deviceTime: Instant = now,
        respond: (time: String) -> (URL) -> HttpURLConnection,
    ): RadarImage {
        val repository =
            RadarRepository { url ->
                val parameters = url.query.split("&").associate { it.substringBefore("=") to it.substringAfter("=") }
                // Nur wenn beide Zeiten gleich sind, ist das Bild eine Messung.
                assertEquals(parameters["time"], parameters["dim_reference_time"])
                val time = parameters.getValue("time")
                requests += time
                respond(time)(url)
            }
        return runBlocking { repository.newestMeasurement(deviceTime) }
    }

    private fun assertUnavailable(respond: (URL) -> HttpURLConnection) {
        assertThrows(RadarUnavailableException::class.java) { load { respond } }
        assertEquals("Fragt nach einem Fehler nicht weiter", 1, requests.size)
    }

    @Test
    fun `asks for the measurement of the last full five minutes`() {
        val image = load { answer(png) }
        assertEquals(listOf("2026-12-29T08:45:00Z"), requests)
        assertEquals(Instant.parse("2026-12-29T08:45:00Z"), image.time)
        assertEquals(Duration.ofSeconds(125), image.age)
        assertArrayEquals(png, image.png)
    }

    @Test
    fun `finds the newest measurement although the device clock is slow`() {
        // Der DWD liefert auch die Messung von vor einer Stunde anstandslos.
        val image = load(deviceTime = now.minusSeconds(3600)) { answer(png) }
        assertEquals(listOf("2026-12-29T07:45:00Z", "2026-12-29T08:45:00Z"), requests)
        assertEquals(Instant.parse("2026-12-29T08:45:00Z"), image.time)
        assertEquals(Duration.ofSeconds(125), image.age)
    }

    @Test
    fun `finds the newest measurement although the device clock is fast`() {
        val image =
            load(deviceTime = now.plusSeconds(3600)) {
                if (it > "2026-12-29T08:40:00Z") xml("InvalidDimensionValue") else answer(png)
            }
        assertEquals(listOf("2026-12-29T09:45:00Z", "2026-12-29T08:45:00Z", "2026-12-29T08:40:00Z"), requests)
        assertEquals(Instant.parse("2026-12-29T08:40:00Z"), image.time)
        assertEquals(Duration.ofSeconds(425), image.age)
    }

    @Test
    fun `falls back to the device clock without a server time`() {
        val image =
            load {
                if (it > "2026-12-29T08:40:00Z") {
                    xml("InvalidDimensionValue", serverTime = null)
                } else {
                    answer(png, serverTime = null)
                }
            }
        assertEquals(Instant.parse("2026-12-29T08:40:00Z"), image.time)
        assertEquals(Duration.ofSeconds(425), image.age)
    }

    @Test
    fun `tells a slow server from a missing connection`() {
        assertThrows(SocketTimeoutException::class.java) {
            load {
                { url ->
                    object : FakeConnection(url) {
                        override fun getResponseCode() = throw SocketTimeoutException()
                    }
                }
            }
        }
        val missing =
            assertThrows(IOException::class.java) {
                load {
                    { url ->
                        object : FakeConnection(url) {
                            override fun connect() = throw SocketTimeoutException()
                        }
                    }
                }
            }
        assertFalse(missing is SocketTimeoutException)
        assertFalse(missing is RadarUnavailableException)
    }

    @Test
    fun `goes back to the newest run that exists and reports its time`() {
        val image = load { if (it > "2026-12-29T08:35:00Z") xml("InvalidDimensionValue") else answer(png) }
        assertEquals(listOf("2026-12-29T08:45:00Z", "2026-12-29T08:40:00Z", "2026-12-29T08:35:00Z"), requests)
        assertEquals(Instant.parse("2026-12-29T08:35:00Z"), image.time)
    }

    @Test
    fun `gives up when there is no recent measurement`() {
        assertThrows(RadarUnavailableException::class.java) { load { xml("InvalidDimensionValue") } }
        assertEquals(6, requests.size)
        assertEquals("2026-12-29T08:20:00Z", requests.last())
    }

    @Test
    fun `recognises an error in XML despite status 200`() = assertUnavailable(xml("LayerNotDefined"))

    @Test
    fun `recognises an overloaded server`() = assertUnavailable(answer("Service Unavailable".toByteArray(), "text/html", status = 503))

    @Test
    fun `rejects an image of another time than requested`() =
        assertUnavailable(answer(png, warning = "99 Default value used: REFERENCE_TIME=[2026-12-29 08:40:00.0]"))

    @Test
    fun `passes on that the server cannot be reached`() {
        val error = assertThrows(IOException::class.java) { load { throw UnknownHostException("maps.dwd.de") } }
        assertFalse(error is RadarUnavailableException)
    }

    @Test
    fun `cancelling disconnects a running download`() =
        runBlocking {
            val reading = CompletableDeferred<Unit>()
            val disconnected = CountDownLatch(1)
            var failure: Throwable? = null
            val repository =
                RadarRepository { url ->
                    object : FakeConnection(url) {
                        override fun getResponseCode(): Int {
                            reading.complete(Unit)
                            disconnected.await()
                            throw SocketException("Socket closed")
                        }

                        override fun getInputStream(): InputStream = error("unreachable")

                        override fun disconnect() = disconnected.countDown()
                    }
                }
            val download =
                launch {
                    try {
                        repository.newestMeasurement(now)
                    } catch (e: IOException) {
                        failure = e
                    }
                }
            withTimeout(5_000) {
                reading.await()
                download.cancelAndJoin()
            }
            assertTrue(download.isCancelled)
            assertEquals("Ein Abbruch ist kein Ladefehler", null, failure)
        }

    private abstract class FakeConnection(
        url: URL,
    ) : HttpURLConnection(url) {
        override fun connect() = Unit

        override fun disconnect() = Unit

        override fun usingProxy() = false
    }
}
