package io.github.stephanullmann.wradar.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.time.Instant

/**
 * Die letzte Antwort des DWD mit der neuesten Messung [run]. [serverTime] und [elapsedMillis] sind derselbe Augenblick
 * auf der Uhr des DWD und in der Zeit seit dem Start des Geräts. Daraus folgt, wie spät es ist, auch wenn die Uhr des
 * Geräts falsch geht. Nach einem Neustart zählt das Gerät wieder ab null, dann fehlt [elapsedMillis].
 */
data class RadarArrival(
    val run: Instant,
    val serverTime: Instant,
    val elapsedMillis: Long?,
) {
    /** Die Uhrzeit des DWD oder null, wenn sie nicht mehr bekannt ist. */
    fun timeAt(elapsedNow: Long): Instant? = elapsedMillis?.let { serverTime.plusMillis(elapsedNow - it) }
}

class SavedRadar(
    val arrival: RadarArrival,
    val frames: Set<RadarFrame>,
)

/**
 * Die Radarbilder als Dateien. Android darf den Ordner jederzeit leeren, deshalb kann jede Datei fehlen.
 * [bootCount] zählt die Starts des Geräts.
 */
class RadarCache(
    private val directory: File,
    private val bootCount: Int,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val arrivalFile = File(directory, "arrival")

    /** Was von früher noch da ist. Alles, was nicht mehr zum Zeitraum gehört, verschwindet dabei. */
    suspend fun restore(): SavedRadar? =
        withContext(dispatcher) {
            val arrival = readArrival()
            deleteAllBut(arrival?.run)
            arrival?.let { SavedRadar(it, framesOf(it.run)) }
        }

    suspend fun frames(newest: Instant): Set<RadarFrame> = withContext(dispatcher) { framesOf(newest) }

    suspend fun save(
        frame: RadarFrame,
        png: ByteArray,
    ) = withContext(dispatcher) { replace(fileOf(frame), png) }

    suspend fun save(arrival: RadarArrival) =
        withContext(dispatcher) {
            val content = with(arrival) { "$run $serverTime $elapsedMillis $bootCount" }
            replace(arrivalFile, content.toByteArray())
        }

    suspend fun read(frame: RadarFrame): ByteArray? =
        withContext(dispatcher) {
            try {
                fileOf(frame).readBytes()
            } catch (_: IOException) {
                null
            }
        }

    suspend fun delete(frame: RadarFrame) {
        withContext(dispatcher) { fileOf(frame).delete() }
    }

    /** Löscht Messungen, die aus dem Zeitraum gefallen sind, und die Vorhersagen früherer Läufe. */
    suspend fun keepOnly(newest: Instant) = withContext(dispatcher) { deleteAllBut(newest) }

    private fun readArrival(): RadarArrival? =
        try {
            val (run, serverTime, elapsedMillis, savedBootCount) = arrivalFile.readText().split(" ")
            RadarArrival(
                Instant.parse(run),
                Instant.parse(serverTime),
                elapsedMillis.toLong().takeIf { savedBootCount.toInt() == bootCount },
            )
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            // Die Datei ist beschädigt. Ohne sie ist unbekannt, wie alt die Bilder sind.
            null
        }

    private fun framesOf(newest: Instant): Set<RadarFrame> {
        val names = directory.list().orEmpty().toSet()
        return radarRange(newest).filter { fileOf(it).name in names }.toSet()
    }

    private fun deleteAllBut(newest: Instant?) {
        val keep = newest?.let(::radarRange).orEmpty().map(::fileOf) + arrivalFile
        directory
            .listFiles()
            .orEmpty()
            .filter { it !in keep }
            .forEach { it.delete() }
    }

    /** Erst schreiben, dann umbenennen: Unter dem richtigen Namen liegt so nie eine halbe Datei. */
    private fun replace(
        file: File,
        content: ByteArray,
    ) {
        directory.mkdirs()
        val unfinished = File(directory, "${file.name}.tmp")
        unfinished.writeBytes(content)
        Files.move(unfinished.toPath(), file.toPath(), ATOMIC_MOVE)
    }

    private fun fileOf(frame: RadarFrame) = File(directory, "${frame.run.epochSecond}_${frame.time.epochSecond}.png")
}
