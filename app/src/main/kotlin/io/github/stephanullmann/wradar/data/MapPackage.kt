package io.github.stephanullmann.wradar.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Duration
import java.time.Instant

/** Die Karte von Deutschland, die mit der App kommt, und die Kacheln, die sie später aus dem Netz holt. */
class MapPackage(
    /** Mit jedem neuen Paket ein anderer. Er steht auch im Paket selbst. */
    private val name: String,
    private val open: () -> InputStream,
    private val storage: MapStorage,
    /** MapLibre liest das Paket nur aus einer echten Datei. Sie liegt hier nur während des Einspielens. */
    private val temporaryFile: File,
    private val lastRecheckFile: File,
    /** Gibt es diese Datei, liegen vielleicht noch Kacheln eines alten Pakets herum. */
    private val cleanUpFile: File,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Instant = Instant::now,
) {
    /**
     * Spielt das Paket ein, falls es fehlt. Ob es da ist, weiß allein der Kachelspeicher. Ein eigener Merker könnte
     * nach einem Abbruch oder einem gelöschten Speicher etwas Falsches sagen. Liefert false, wenn das Paket fehlt.
     * Ein altes Paket verschwindet erst, wenn das neue vollständig da ist.
     */
    suspend fun install(): Boolean =
        try {
            val installed = storage.packages()
            if (name !in installed) {
                withContext(dispatcher) { open().use { input -> temporaryFile.outputStream().use(input::copyTo) } }
                storage.import(temporaryFile)
            }
            removeOutdated(installed - name)
            true
        } catch (_: IOException) {
            false
        } finally {
            withContext(NonCancellable + dispatcher) { temporaryFile.delete() }
        }

    /**
     * Ein neues Paket bringt neue Kacheladressen mit. Unter den alten fragt niemand mehr. MapLibre gibt die Kacheln eines
     * entfernten Pakets nur frei und weiß danach nicht mehr, woher sie kamen. Damit das Aufräumen auch nach einem Abbruch
     * zu Ende geht, merkt sich die App vorher, dass es begonnen hat.
     */
    private suspend fun removeOutdated(outdated: Set<String>) {
        try {
            val unfinished =
                withContext(dispatcher) {
                    if (outdated.isNotEmpty()) cleanUpFile.createNewFile()
                    cleanUpFile.exists()
                }
            if (!unfinished) return
            outdated.forEach { storage.remove(it) }
            storage.clearCache()
            withContext(dispatcher) { cleanUpFile.delete() }
        } catch (_: IOException) {
            // Das neue Paket ist da. Aufgeräumt wird beim nächsten Start.
        }
    }

    /**
     * Der Server erklärt Kacheln für zehn Jahre haltbar. Damit neue Straßen trotzdem ankommen, lässt die App alle
     * Kacheln außerhalb des Pakets nach 30 Tagen neu prüfen. Liegt die letzte Prüfung mehr als 30 Tage in der Zukunft,
     * ging die Uhr des Geräts damals falsch, und die Prüfung ist ebenfalls fällig. Kleinere Korrekturen der Uhr sind normal.
     */
    suspend fun recheckTilesIfDue() {
        try {
            val due =
                withContext(dispatcher) {
                    val last = readLastRecheck()
                    val now = now()
                    val waiting = last != null && Duration.between(last, now).abs() < RECHECK_INTERVAL
                    // Zuerst merken: Lässt sich nichts speichern, würde die App sonst bei jedem Start neu prüfen.
                    if (!waiting) lastRecheckFile.writeText("$now")
                    last != null && !waiting
                }
            if (due) storage.recheckCache()
        } catch (_: IOException) {
            // Die gespeicherten Kacheln bleiben, wie sie sind.
        }
    }

    private fun readLastRecheck(): Instant? =
        try {
            Instant.parse(lastRecheckFile.readText())
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            // Die Datei ist beschädigt. Dann beginnt die Frist von vorn.
            null
        }

    private companion object {
        val RECHECK_INTERVAL: Duration = Duration.ofDays(30)
    }
}
