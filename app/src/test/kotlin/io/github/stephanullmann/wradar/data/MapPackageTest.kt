package io.github.stephanullmann.wradar.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Duration
import java.time.Instant
import java.util.Properties

@OptIn(ExperimentalCoroutinesApi::class)
class MapPackageTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val temporaryFile by lazy { File(folder.root, "map-package.db") }
    private val lastRecheckFile by lazy { File(folder.root, "last-tile-recheck") }
    private val cleanUpFile by lazy { File(folder.root, "map-clean-up") }

    /** Ein Speicher, der sich wie der von MapLibre merkt, was in ihm liegt. */
    private inner class FakeStorage : MapStorage {
        val content = mutableSetOf<String>()

        /** Kacheln ohne Paket. MapLibre behält auch die eines entfernten Pakets, bis jemand sie löscht. */
        val loose = mutableSetOf<String>()
        val calls = mutableListOf<String>()
        var failure: IOException? = null
        var beforeImport: suspend () -> Unit = {}

        /** Läuft vor und nach jedem Schritt. */
        var between: () -> Unit = {}

        override suspend fun packages() = content.toSet()

        override suspend fun import(file: File) =
            step("import") {
                beforeImport()
                failure?.let { throw it }
                content += file.readText()
            }

        override suspend fun remove(name: String) =
            step("remove $name") {
                content -= name
                loose += name
            }

        override suspend fun clearCache() = step("clear") { loose.clear() }

        private suspend fun step(
            call: String,
            action: suspend () -> Unit,
        ) {
            between()
            action()
            calls += call
            between()
        }

        override suspend fun recheckCache() {
            calls += "recheck"
        }
    }

    private val storage = FakeStorage()
    private var now = Instant.parse("2026-12-29T12:00:00Z")

    private fun mapPackage(
        name: String = "karte-1",
        open: () -> InputStream = { ByteArrayInputStream(name.toByteArray()) },
    ) = MapPackage(name, open, storage, temporaryFile, lastRecheckFile, cleanUpFile, UnconfinedTestDispatcher(), { now })

    @Test
    fun `installs the package once and leaves no copy behind`() =
        runTest {
            assertTrue(mapPackage().install())
            assertEquals(setOf("karte-1"), storage.content)
            assertFalse(temporaryFile.exists())
            assertTrue(mapPackage(open = { error("Schon da") }).install())
            assertEquals(listOf("import"), storage.calls)
        }

    @Test
    fun `a new package replaces the old one and the tiles of its time`() =
        runTest {
            mapPackage("karte-1").install()
            assertTrue(mapPackage("karte-2").install())
            assertEquals(setOf("karte-2"), storage.content)
            assertEquals(listOf("import", "import", "remove karte-1", "clear"), storage.calls)
            mapPackage("karte-2").install()
            assertEquals("Aufgeräumt wird nur einmal", 4, storage.calls.size)
        }

    /** Ersetzt ein Paket und bricht an der [stop]-ten Stelle mit [problem] ab. Liefert null, wenn es keine solche gibt. */
    private suspend fun replaceUntil(
        stop: Int,
        problem: Throwable,
    ): Boolean? {
        storage.content.clear()
        storage.loose.clear()
        mapPackage("karte-1").install()
        storage.loose += "aus dem Netz"
        var places = 0
        storage.between = { if (places++ == stop) throw problem }
        val installed =
            try {
                mapPackage("karte-2").install()
            } catch (_: Killed) {
                false
            }
        storage.between = {}
        return installed.takeIf { places > stop }
    }

    private class Killed : Error()

    @Test
    fun `a replacement survives being killed between any two steps`() =
        runTest {
            var stop = 0
            while (replaceUntil(stop, Killed()) != null) {
                assertTrue("Stelle $stop", storage.content.isNotEmpty())
                assertTrue(mapPackage("karte-2").install())
                assertEquals("Stelle $stop", setOf("karte-2"), storage.content)
                assertEquals("Stelle $stop", emptySet<String>(), storage.loose)
                assertFalse(cleanUpFile.exists())
                stop++
            }
            assertEquals("Vor und nach Einspielen, Entfernen und Leeren", 6, stop)
        }

    @Test
    fun `a replacement survives a failure of any step`() =
        runTest {
            var stop = 0
            while (true) {
                val installed = replaceUntil(stop, IOException("Speicher voll")) ?: break
                assertEquals("Ab dem Aufräumen gilt das neue Paket als eingespielt", stop > 1, installed)
                assertTrue("Stelle $stop", storage.content.isNotEmpty())
                assertTrue(mapPackage("karte-2").install())
                assertEquals("Stelle $stop", setOf("karte-2"), storage.content)
                assertEquals("Stelle $stop", emptySet<String>(), storage.loose)
                stop++
            }
            assertEquals(6, stop)
        }

    @Test
    fun `the old package and its tiles stay when the new one cannot be copied`() =
        runTest {
            mapPackage("karte-1").install()
            storage.loose += "aus dem Netz"
            assertFalse(mapPackage("karte-2", open = { throw IOException("Speicher voll") }).install())
            assertEquals(setOf("karte-1"), storage.content)
            assertEquals(setOf("aus dem Netz"), storage.loose)
        }

    @Test
    fun `keeps cached tiles when there was no package before`() =
        runTest {
            mapPackage().install()
            assertFalse("clear" in storage.calls)
        }

    @Test
    fun `a failed import is reported and tried again on the next start`() =
        runTest {
            storage.failure = IOException("Speicher voll")
            assertFalse(mapPackage().install())
            assertFalse(temporaryFile.exists())
            storage.failure = null
            assertTrue(mapPackage().install())
            assertEquals(setOf("karte-1"), storage.content)
        }

    @Test
    fun `a full device while copying is reported and leaves no half copy`() =
        runTest {
            val broken =
                object : InputStream() {
                    var rest = 100_000

                    override fun read() = if (rest-- > 0) 1 else throw IOException("Speicher voll")
                }
            assertFalse(mapPackage(open = { broken }).install())
            assertFalse(temporaryFile.exists())
            assertEquals(emptyList<String>(), storage.calls)
        }

    @Test
    fun `an interrupted import leaves no copy and is not taken for done`() =
        runTest {
            storage.beforeImport = { CompletableDeferred<Unit>().await() }
            val start = launch(UnconfinedTestDispatcher(testScheduler)) { mapPackage().install() }
            assertTrue(temporaryFile.exists())
            start.cancelAndJoin()
            assertFalse(temporaryFile.exists())
            storage.beforeImport = {}
            assertTrue(mapPackage().install())
            assertEquals(listOf("import"), storage.calls)
        }

    @Test
    fun `a copy left by a killed app is overwritten or deleted`() =
        runTest {
            temporaryFile.writeText("abgebrochene Kopie, länger als das Paket")
            mapPackage().install()
            assertEquals(setOf("karte-1"), storage.content)
            temporaryFile.writeText("Kopie, nach deren Einspielen die App endete")
            mapPackage().install()
            assertFalse(temporaryFile.exists())
        }

    @Test
    fun `tiles are rechecked once every thirty days`() =
        runTest {
            mapPackage().recheckTilesIfDue()
            now += Duration.ofDays(30) - Duration.ofSeconds(1)
            mapPackage().recheckTilesIfDue()
            assertEquals(emptyList<String>(), storage.calls)
            now += Duration.ofSeconds(1)
            repeat(3) { mapPackage().recheckTilesIfDue() }
            assertEquals(listOf("recheck"), storage.calls)
            now += Duration.ofDays(30)
            mapPackage().recheckTilesIfDue()
            assertEquals(listOf("recheck", "recheck"), storage.calls)
        }

    @Test
    fun `a clock that was ahead does not put off the recheck for years`() =
        runTest {
            val right = now
            now += Duration.ofDays(3650)
            mapPackage().recheckTilesIfDue()
            now = right
            repeat(2) { mapPackage().recheckTilesIfDue() }
            assertEquals(listOf("recheck"), storage.calls)
        }

    @Test
    fun `a clock set back a little does not start a recheck`() =
        runTest {
            val start = now
            mapPackage().recheckTilesIfDue()
            now -= Duration.ofMillis(1)
            mapPackage().recheckTilesIfDue()
            now -= Duration.ofHours(2)
            mapPackage().recheckTilesIfDue()
            assertEquals(emptyList<String>(), storage.calls)
            now = start + Duration.ofDays(30)
            mapPackage().recheckTilesIfDue()
            assertEquals(listOf("recheck"), storage.calls)
        }

    @Test
    fun `a damaged note starts the thirty days again`() =
        runTest {
            lastRecheckFile.writeText("gestern")
            mapPackage().recheckTilesIfDue()
            now += Duration.ofDays(30)
            mapPackage().recheckTilesIfDue()
            assertEquals(listOf("recheck"), storage.calls)
        }

    @Test
    fun `without room for the note the tiles are left alone`() =
        runTest {
            lastRecheckFile.mkdir()
            repeat(2) { mapPackage().recheckTilesIfDue() }
            assertEquals(emptyList<String>(), storage.calls)
        }

    /** Sonst sucht die Karte Kacheln unter einer Adresse, die im Paket nicht vorkommt. */
    @Test
    fun `both styles ask for the tiles of the package`() {
        val name =
            Properties()
                .apply { File("map-package.properties").reader().use(::load) }
                .getProperty("name")
        for (file in listOf("style.json", "style-dark.json")) {
            val style = File("src/main/assets/map/$file").readText()
            val dates = Regex("""openfreemap\.org/planet/(\d{8})_\d{6}_pt/\{z}/\{x}/\{y}\.pbf""").findAll(style)
            assertEquals(file, listOf(name), dates.map { "karte-" + it.groupValues[1] }.toList())
        }
    }
}
