package io.github.stephanullmann.wradar.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant

class RadarCacheTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** Den Ordner legt erst der Cache an, so wie nach dem Installieren. */
    private val directory by lazy { File(folder.root, "radar") }
    private val cache by lazy { RadarCache(directory, bootCount = 1) }

    private val run = Instant.parse("2026-12-29T08:45:00Z")
    private val arrival = RadarArrival(run, serverTime = run + Duration.ofMinutes(4), elapsedMillis = 1_000)
    private val measurement = RadarFrame(run, run)
    private val oldest = RadarFrame(run - Duration.ofHours(1), run - Duration.ofHours(1))
    private val forecast = RadarFrame(run + Duration.ofMinutes(5), run)
    private val png = byteArrayOf(1, 2, 3)

    @Test
    fun `gives back what was saved`() =
        runTest {
            cache.save(measurement, png)
            cache.save(forecast, png)
            cache.save(arrival)
            val saved = checkNotNull(RadarCache(directory, bootCount = 1).restore())
            assertEquals(arrival, saved.arrival)
            assertEquals(setOf(measurement, forecast), saved.frames)
            assertArrayEquals(png, cache.read(forecast))
        }

    @Test
    fun `after a restart of the device the time is unknown`() =
        runTest {
            cache.save(measurement, png)
            cache.save(arrival)
            val saved = checkNotNull(RadarCache(directory, bootCount = 2).restore())
            assertEquals(run, saved.arrival.run)
            assertEquals(null, saved.arrival.timeAt(elapsedNow = 5_000))
        }

    @Test
    fun `the time of the server goes on with the device`() = assertEquals(run + Duration.ofMinutes(5), arrival.timeAt(elapsedNow = 61_000))

    @Test
    fun `a new run replaces all forecasts and drops the oldest measurement`() =
        runTest {
            cache.save(oldest, png)
            cache.save(measurement, png)
            cache.save(forecast, png)
            val next = run + RADAR_STEP
            cache.keepOnly(next)
            assertEquals(setOf(measurement), cache.frames(next))
            assertEquals("Die Dateien sind wirklich weg", 1, directory.list()?.size)
        }

    @Test
    fun `a forecast never passes for the measurement of the same time`() =
        runTest {
            cache.save(forecast, png)
            val next = forecast.time
            assertEquals(null, cache.read(RadarFrame(next, next)))
            assertEquals(emptySet<RadarFrame>(), cache.frames(next))
        }

    @Test
    fun `an emptied folder is nothing to worry about`() =
        runTest {
            cache.save(measurement, png)
            cache.save(arrival)
            directory.deleteRecursively()
            assertEquals(null, cache.read(measurement))
            assertEquals(null, cache.restore())
            cache.save(measurement, png)
            assertArrayEquals(png, cache.read(measurement))
        }

    @Test
    fun `images of unknown age are deleted`() =
        runTest {
            cache.save(measurement, png)
            for (damaged in listOf("", "$run", "$run $run x 1", "gestern $run 1 1")) {
                File(directory, "arrival").writeText(damaged)
                assertEquals(null, cache.restore())
                assertEquals(null, cache.read(measurement))
            }
        }

    @Test
    fun `an interrupted write neither damages the old image nor leaves a readable half`() =
        runTest {
            cache.save(measurement, png)
            cache.save(arrival)
            // Schon das Schreiben der vorläufigen Datei scheitert, denn unter ihrem Namen liegt ein Ordner.
            val unfinished = File(directory, "${run.epochSecond}_${run.epochSecond}.png.tmp").apply { mkdir() }
            assertTrue(runCatching { cache.save(measurement, byteArrayOf(9)) }.exceptionOrNull() is IOException)
            assertArrayEquals(png, cache.read(measurement))
            // Abgebrochen, bevor die Datei ihren richtigen Namen hatte.
            unfinished.delete()
            File(directory, "${run.epochSecond}_${forecast.time.epochSecond}.png.tmp").writeBytes(png)
            assertEquals(null, cache.read(forecast))
            assertEquals(setOf(measurement), checkNotNull(cache.restore()).frames)
            assertEquals("Auch der Rest verschwindet", 2, directory.list()?.size)
        }
}
