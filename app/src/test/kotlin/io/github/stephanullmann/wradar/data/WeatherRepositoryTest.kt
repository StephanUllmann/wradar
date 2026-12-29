package io.github.stephanullmann.wradar.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class WeatherRepositoryTest {
    private val requests = mutableListOf<URL>()

    private fun load(
        body: ByteArray,
        status: Int = 200,
    ): Forecast {
        val repository =
            WeatherRepository { url ->
                requests += url
                object : HttpURLConnection(url) {
                    override fun connect() = Unit

                    override fun disconnect() = Unit

                    override fun usingProxy() = false

                    override fun getResponseCode() = status

                    override fun getInputStream() = body.inputStream()
                }
            }
        return runBlocking { repository.forecast("10384") }
    }

    private fun zip(content: ByteArray) =
        ByteArrayOutputStream()
            .also { bytes ->
                ZipOutputStream(bytes).use {
                    it.putNextEntry(ZipEntry("MOSMIX_L_2026122915_10384.kml"))
                    it.write(content)
                }
            }.toByteArray()

    /** Aufgebaut wie eine echte Datei des DWD, nur kürzer. */
    private fun kml(
        temperatures: String = "280.75 280.65 - 272.75",
        codes: String = "3.00 61.00 - 95.00",
        cloudCovers: String = "100.00 87.00 12.00 -",
        doctype: String = "",
    ) = """<?xml version="1.0" encoding="ISO-8859-1" standalone="yes"?>$doctype
<kml:kml xmlns:dwd="https://opendata.dwd.de/weather/lib/pointforecast_dwd_extension_V1_0.xsd" xmlns:kml="http://www.opengis.net/kml/2.2">
  <kml:Document><kml:ExtendedData><dwd:ProductDefinition>
    <dwd:IssueTime>2026-12-29T15:00:00.000Z</dwd:IssueTime>
    <dwd:ForecastTimeSteps>
      <dwd:TimeStep>2026-12-29T16:00:00.000Z</dwd:TimeStep>
      <dwd:TimeStep>2026-12-29T17:00:00.000Z</dwd:TimeStep>
      <dwd:TimeStep>2026-12-29T18:00:00.000Z</dwd:TimeStep>
      <dwd:TimeStep>2026-12-29T19:00:00.000Z</dwd:TimeStep>
    </dwd:ForecastTimeSteps>
  </dwd:ProductDefinition></kml:ExtendedData>
  <kml:Placemark><kml:description>KÖLN</kml:description><kml:ExtendedData>
    <dwd:Forecast dwd:elementName="PPPP"><dwd:value>  1.00 2.00 3.00 4.00</dwd:value></dwd:Forecast>
    <dwd:Forecast dwd:elementName="TTT"><dwd:value>   $temperatures </dwd:value></dwd:Forecast>
    <dwd:Forecast dwd:elementName="ww"><dwd:value>   $codes </dwd:value></dwd:Forecast>
    <dwd:Forecast dwd:elementName="Neff"><dwd:value>   $cloudCovers </dwd:value></dwd:Forecast>
  </kml:ExtendedData></kml:Placemark></kml:Document>
</kml:kml>""".toByteArray(Charsets.ISO_8859_1)

    private fun assertUnusable(
        body: ByteArray,
        status: Int = 200,
    ) {
        val error = assertThrows(IOException::class.java) { load(body, status) }
        assertFalse("Der Ort gehört nicht in Fehlermeldungen", "10384" in error.stackTraceToString())
    }

    @Test
    fun `reads run, hours and missing values`() {
        val forecast = load(zip(kml()))
        assertEquals(Instant.parse("2026-12-29T15:00:00Z"), forecast.run)

        fun time(hour: Int) = Instant.parse("2026-12-29T$hour:00:00Z")
        assertEquals(
            listOf(
                ForecastHour(time(16), celsius = 8, code = 3, cloudCover = 100.0),
                // 280,65 K sind genau 7,5 °C.
                ForecastHour(time(17), celsius = 8, code = 61, cloudCover = 87.0),
                ForecastHour(time(18), celsius = null, code = null, cloudCover = 12.0),
                // −0,4 °C ist gerundet null, ohne Minus.
                ForecastHour(time(19), celsius = 0, code = 95, cloudCover = null),
            ),
            forecast.hours,
        )
    }

    @Test
    fun `asks only for the place`() {
        load(zip(kml()))
        val place = "https://opendata.dwd.de/weather/local_forecasts/mos/MOSMIX_L/single_stations/10384"
        assertEquals(listOf(URL("$place/kml/MOSMIX_L_LATEST_10384.kmz")), requests)
    }

    @Test
    fun `nonsense instead of a number counts as missing`() {
        val hours =
            load(
                zip(
                    kml(
                        temperatures = "NaN 1e999 0.00 abc",
                        codes = "NaN 1e999 -1.00 abc",
                        cloudCovers = "NaN -5.00 101.00 0.00",
                    ),
                ),
            ).hours
        assertEquals(listOf(null, null, null, null), hours.map { it.celsius })
        assertEquals(listOf(null, null, null, null), hours.map { it.code })
        assertEquals(listOf(null, null, null, 0.0), hours.map { it.cloudCover })
    }

    @Test
    fun `values that belong to no hour make the file unusable`() = assertUnusable(zip(kml(temperatures = "280.75 280.65")))

    @Test
    fun `a server error, a web page and damaged files are unusable`() {
        assertUnusable(zip(kml()), status = 404)
        assertUnusable("<html>Wartung</html>".toByteArray())
        assertUnusable(zip(kml()).let { it.copyOf(it.size / 2) })
        assertUnusable(zip(kml().let { it.copyOf(it.size / 2) }))
        assertUnusable(zip("<kml/>".toByteArray()))
    }

    @Test
    fun `a small file that unpacks to a huge one is unusable`() = assertUnusable(zip(kml(doctype = " ".repeat(5_000_000))))

    @Test
    fun `the file cannot include other files`() {
        val secret = File.createTempFile("geheim", ".txt").apply { writeText("280.75 280.65 280.65 272.75") }
        try {
            assertUnusable(zip(kml("&secret;", doctype = """<!DOCTYPE kml [<!ENTITY secret SYSTEM "${secret.toURI()}">]>""")))
        } finally {
            secret.delete()
        }
    }

    private fun hourAt(time: String) = load(zip(kml())).hourAt(Instant.parse(time))?.time?.toString()

    @Test
    fun `chooses the nearest full hour and the later one in the middle`() {
        assertEquals("2026-12-29T17:00:00Z", hourAt("2026-12-29T17:25:00Z"))
        assertEquals("2026-12-29T18:00:00Z", hourAt("2026-12-29T17:30:00Z"))
        assertEquals("2026-12-29T18:00:00Z", hourAt("2026-12-29T18:00:00Z"))
    }

    @Test
    fun `before the first hour that one counts for up to an hour`() {
        assertEquals("2026-12-29T16:00:00Z", hourAt("2026-12-29T15:00:00Z"))
        assertNull(hourAt("2026-12-29T14:55:00Z"))
        assertNull("Nach dem Ende", hourAt("2026-12-29T19:30:00Z"))
    }
}
