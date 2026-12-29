package io.github.stephanullmann.wradar.data

import org.maplibre.android.ModuleProvider
import org.maplibre.android.ModuleProviderImpl
import org.maplibre.android.http.HttpRequest
import org.maplibre.android.http.HttpResponder

/**
 * Ab diesem Jahr liegt das Änderungsdatum, das `tools/build_map_package.py` den Kacheln eines Pakets gibt. Eine Kachel aus
 * dem Netz kann es nicht tragen, denn MapLibre versteht in Antworten kein Datum nach 2037.
 */
private const val PACKAGE_YEAR = 2100
private const val NOT_MODIFIED = 304

/** Statt eines festen Datums, das ebenfalls nach 2037 läge. */
private const val VALID_FOR_DECADES = "max-age=2000000000"

/** MapLibre erzeugt jede seiner Anfragen über so einen Provider. */
class PackageAwareModules(
    private val default: ModuleProvider = ModuleProviderImpl(),
) : ModuleProvider by default {
    override fun createHttpRequest(): HttpRequest = PackageRequest(default.createHttpRequest())
}

/**
 * Lässt Kacheln aus dem Paket nie beim Server nachfragen. Kommt das Netz zurück, will MapLibre alle Kacheln prüfen, die
 * es ohne Netz gezeigt hat, auch die aus dem Paket. Der Server erführe so den Kartenausschnitt und verkürzte außerdem
 * ihre Haltbarkeit. Die Anfrage nennt das Änderungsdatum der gespeicherten Kachel, daran ist das Paket zu erkennen.
 */
class PackageRequest(
    private val network: HttpRequest,
) : HttpRequest by network {
    override fun executeRequest(
        httpRequest: HttpResponder,
        nativePtr: Long,
        resourceUrl: String?,
        dataRange: String?,
        etag: String?,
        modified: String?,
        offlineUsage: Boolean,
    ) {
        if (isPackageDate(modified)) {
            httpRequest.onResponse(NOT_MODIFIED, null, null, VALID_FOR_DECADES, null, null, null, null)
        } else {
            network.executeRequest(httpRequest, nativePtr, resourceUrl, dataRange, etag, modified, offlineUsage)
        }
    }

    /** MapLibre schreibt das Datum immer wie „Fri, 01 Jan 2100 00:00:00 GMT“. Ohne Datum ist der Text leer. */
    private fun isPackageDate(modified: String?) = (modified?.split(" ")?.getOrNull(3)?.toIntOrNull() ?: 0) >= PACKAGE_YEAR
}
