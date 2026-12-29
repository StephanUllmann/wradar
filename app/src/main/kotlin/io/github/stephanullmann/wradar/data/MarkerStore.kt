package io.github.stephanullmann.wradar.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

/** Eine eigene Markierung. Name und Position verraten, wo jemand wohnt oder oft ist, und gehören nie ins Protokoll. */
data class Marker(
    val id: String,
    /** Ohne Zeilenumbruch, denn in der Datei hat jede Markierung genau eine Zeile. */
    val name: String,
    val position: Position,
)

// Auf der JVM erfasst \s weniger Leerraum als auf Android, etwa nicht den Zeilenumbruch U+0085.
private val WHITESPACE = Regex("[\\s\\p{Z}\u0085]+")

internal fun normalizeMarkerName(input: String) = input.replace(WHITESPACE, " ").trim()

/**
 * Alle Markierungen in einer Textdatei. Je Zeile stehen dort Kennung, Breitengrad, Längengrad und Name, durch
 * Tabulatoren getrennt. Die letzte Zeile ist immer [END]. Fehlt sie, ist die Datei unvollständig.
 */
class MarkerStore(
    private val file: File,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private var unreadableAtStart = false

    /** Wirft eine IOException, wenn es die Datei gibt, sie sich aber nicht lesen lässt. */
    suspend fun read(): List<Marker> =
        access.withLock {
            try {
                withContext(dispatcher) { readFile() }.also { unreadableAtStart = false }
            } catch (error: IOException) {
                unreadableAtStart = true
                throw error
            }
        }

    /**
     * Ändert, was wirklich in der Datei steht, und liefert den neuen Stand. So geht auch dann nichts verloren, wenn
     * das Lesen beim Start noch läuft oder gescheitert ist. Bei einer IOException gilt weiter der alte Stand.
     */
    suspend fun change(change: (List<Marker>) -> List<Marker>): List<Marker> =
        access.withLock {
            withContext(dispatcher) {
                val stored =
                    try {
                        readFile()
                    } catch (error: IOException) {
                        // Nur nach der Warnung beim Start dürfen wir mit einer leeren Liste neu anfangen.
                        if (!unreadableAtStart) throw error
                        null
                    }
                change(stored.orEmpty()).also {
                    replaceFile(it, unreadable = stored == null)
                    unreadableAtStart = false
                }
            }
        }

    private fun readFile(): List<Marker> =
        try {
            decode(Files.readAllBytes(file.toPath()))
        } catch (_: NoSuchFileException) {
            emptyList()
        }

    private fun decode(bytes: ByteArray): List<Marker> =
        try {
            // Streng gelesen: Sonst würden aus kaputten Bytes Ersatzzeichen, und das nächste Speichern behielte sie.
            val lines = bytes.decodeToString(throwOnInvalidSequence = true).split("\n")
            require(lines.last() == END)
            val markers = lines.dropLast(1).map(::parse)
            // Mit derselben Kennung würden beim Löschen einer Markierung gleich mehrere verschwinden.
            require(markers.distinctBy { it.id }.size == markers.size)
            markers
        } catch (_: RuntimeException) {
            // Ohne die Ursache, denn in ihr stünde ein Stück der Datei.
            throw IOException("Die Datei mit den Markierungen ist beschädigt")
        }

    private fun parse(line: String): Marker {
        val (id, latitude, longitude, name) = line.split("\t", limit = 4)
        require(id.isNotBlank() && normalizeMarkerName(name).isNotEmpty())
        val position = Position(latitude.toDouble(), longitude.toDouble())
        // Mit einer unmöglichen Position stürzte die Karte ab, und zwar bei jedem Start.
        require(position.latitude in -90.0..90.0 && position.longitude in -180.0..180.0)
        return Marker(id, name, position)
    }

    /** Erst ganz schreiben, dann umbenennen. Eine unlesbare alte Datei bleibt unter anderem Namen liegen. */
    private fun replaceFile(
        markers: List<Marker>,
        unreadable: Boolean,
    ) {
        val lines = markers.map { with(it) { "$id\t${position.latitude}\t${position.longitude}\t$name" } } + END
        val bytes = lines.joinToString("\n").encodeToByteArray(throwOnInvalidSequence = true)
        // Auch mit Tabulatoren und Zeilenumbrüchen muss der Leser genau dieselben Markierungen zurückbekommen.
        if (decode(bytes) != markers) throw IOException("Die Markierungen lassen sich nicht unverändert speichern")
        val unfinished = File("${file.path}.tmp")
        FileOutputStream(unfinished).use {
            it.write(bytes)
            // Sonst könnte nach einem Stromausfall unter dem richtigen Namen eine leere Datei liegen.
            it.fd.sync()
        }
        if (unreadable) Files.move(file.toPath(), File("${file.path}.damaged-${System.currentTimeMillis()}").toPath())
        Files.move(unfinished.toPath(), file.toPath(), ATOMIC_MOVE)
    }

    private companion object {
        const val END = "Ende"

        // Auch zwei gleichzeitig aktive ViewModels schreiben dieselbe Datei und dieselbe vorläufige Fassung.
        val access = Mutex()
    }
}
