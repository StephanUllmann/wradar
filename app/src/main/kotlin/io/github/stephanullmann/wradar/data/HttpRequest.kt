package io.github.stephanullmann.wradar.data

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException

private const val CONNECT_TIMEOUT_MS = 15_000

/** Unter Last braucht der DWD schon einmal über 20 Sekunden für ein Bild. */
private const val READ_TIMEOUT_MS = 45_000

/** Eine Anfrage, die ein Abbruch der Coroutine sofort beendet. */
internal suspend fun <T> request(
    open: () -> HttpURLConnection,
    read: HttpURLConnection.() -> T,
): T =
    try {
        withContext(Dispatchers.IO) {
            val connection = open()
            // Lesen blockiert den Thread und bemerkt einen Abbruch nicht, erst das Trennen beendet es.
            val disconnectAtEnd =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        connection.disconnect()
                    }
                }
            try {
                ensureActive()
                connection.read()
            } finally {
                disconnectAtEnd.cancel()
            }
        }
    } catch (e: IOException) {
        // Nach einem Abbruch ist die getrennte Verbindung kein Fehler des DWD.
        currentCoroutineContext().ensureActive()
        throw e
    }

internal fun HttpURLConnection.connectInTime() {
    connectTimeout = CONNECT_TIMEOUT_MS
    readTimeout = READ_TIMEOUT_MS
    try {
        connect()
    } catch (e: SocketTimeoutException) {
        // Ab hier heißt eine SocketTimeoutException nur noch: verbunden, aber der Server ist zu langsam.
        throw ConnectException(e.message)
    }
}
