package io.github.stephanullmann.wradar.data

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class MarkerStoreTest {
    private val directory = Files.createTempDirectory("markers").toFile()
    private val file = File(directory, "markers.txt")
    private val store = MarkerStore(file)
    private val home = Marker("1", "Zuhause", Position(52.52, 13.405))
    private val garden = Marker("2", "Gärtnerei Groß & Söhne", Position(-33.8688197, -0.000012))

    private fun setAside() = directory.listFiles().orEmpty().filter { "damaged" in it.name }

    private suspend fun assertFails(access: suspend () -> Unit) {
        val failure = runCatching { access() }.exceptionOrNull()
        assertTrue("$failure", failure is IOException)
    }

    @After
    fun cleanUp() {
        directory.deleteRecursively()
    }

    @Test
    fun `no file means no markers`() = runTest { assertEquals(emptyList<Marker>(), store.read()) }

    @Test
    fun `reads back exactly what was saved`() =
        runTest {
            val odd = Marker("3", "Ende \t \"Ä\" \\n 🌻 مرحبا; 1,5", Position(90.0, 180.0))
            assertEquals(listOf(home, garden, odd), store.change { listOf(home, garden, odd) })
            assertEquals(listOf(home, garden, odd), MarkerStore(file).read())
            store.change { emptyList() }
            assertEquals(emptyList<Marker>(), MarkerStore(file).read())
            assertEquals(listOf(file), directory.listFiles().orEmpty().toList())
        }

    @Test
    fun `a broken surrogate pair is not silently replaced`() =
        runTest {
            store.change { listOf(home) }
            assertFails { store.change { it + garden.copy(name = "Garten \uD83C") } }
            assertEquals(listOf(home), store.read())
        }

    @Test
    fun `never replaces a readable file with an invalid change`() =
        runTest {
            store.change { listOf(home) }
            val invalid =
                listOf(
                    garden.copy(name = " "),
                    garden.copy(name = "\u0085"),
                    garden.copy(name = "Garten\n3\t1\t2\tBüro"),
                    garden.copy(id = ""),
                    garden.copy(id = "2\t1"),
                    garden.copy(id = home.id),
                    garden.copy(id = "\uD83C"),
                    garden.copy(position = Position(Double.NaN, 0.0)),
                    garden.copy(position = Position(0.0, Double.POSITIVE_INFINITY)),
                    garden.copy(position = Position(-91.0, 0.0)),
                    garden.copy(position = Position(0.0, 181.0)),
                )
            for (marker in invalid) {
                assertFails { store.change { it + marker } }
                assertEquals(listOf(home), MarkerStore(file).read())
            }
        }

    @Test
    fun `a change starts from what is in the file`() =
        runTest {
            MarkerStore(file).change { it + home }
            assertEquals(listOf(home, garden), store.change { it + garden })
        }

    @Test
    fun `two activities keep both changes`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val first = MarkerStore(file, dispatcher)
            val second = MarkerStore(file, dispatcher)
            first.change { before ->
                launch(dispatcher, start = CoroutineStart.UNDISPATCHED) { second.change { it + garden } }
                before + home
            }
            assertEquals(listOf(home, garden), store.read())
        }

    @Test
    fun `recognizes every kind of damage`() =
        runTest {
            store.change { listOf(home, garden) }
            val intact = file.readBytes()
            val text = intact.decodeToString()
            val damaged =
                (0..<intact.size).map { intact.copyOf(it) } +
                    listOf(
                        text.replace("\n2\t", "\n1\t"),
                        text.removePrefix("1"),
                        text.replace("Zuhause", "  "),
                        text.replace("52.52", "NaN"),
                        text.replace("52.52", "95.0"),
                        text.replace("13.405", "Infinity"),
                        text.replace("13.405", "dreizehn"),
                        text.replace("\t", " "),
                    ).map { it.toByteArray() } +
                    text.toByteArray(Charsets.ISO_8859_1)
            for (content in damaged) {
                file.writeBytes(content)
                assertFails { store.read() }
            }
        }

    @Test
    fun `an unreadable file is set aside before the next save`() =
        runTest {
            file.writeText("Unsinn")
            assertFails { store.read() }
            assertEquals("Unsinn", file.readText())
            assertEquals(listOf(home), store.change { it + home })
            assertEquals("Unsinn", setAside().single().readText())
            assertEquals(listOf(home), store.read())
        }

    @Test
    fun `a previous warning does not allow discarding a later file`() =
        runTest {
            file.writeText("Unsinn")
            assertFails { store.read() }
            store.change { it + home }
            file.writeText("Neuer Fehler")
            assertFails { store.change { it + garden } }
            assertEquals("Neuer Fehler", file.readText())
            assertEquals("Unsinn", setAside().single().readText())
        }

    @Test
    fun `a failed save changes nothing`() =
        runTest {
            store.change { listOf(home) }
            val before = file.readText()
            // Unter diesem Namen entsteht die neue Fassung. Ein Ordner dort lässt das Schreiben scheitern.
            val obstacle = File(directory, "markers.txt.tmp").apply { mkdir() }
            assertFails { store.change { it + garden } }
            assertEquals(before, file.readText())

            file.writeText("Unsinn")
            assertFails { store.read() }
            assertFails { store.change { it + garden } }
            assertEquals("Unsinn", file.readText())
            assertTrue(setAside().isEmpty())

            obstacle.delete()
            store.change { it + garden }
            assertFalse(obstacle.exists())
        }
}
