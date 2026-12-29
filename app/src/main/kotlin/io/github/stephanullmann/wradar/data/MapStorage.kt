package io.github.stephanullmann.wradar.data

import android.content.Context
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import org.maplibre.android.MapLibre
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val MAP_CACHE_BYTES = 200L * 1024 * 1024

/** Der Kachelspeicher der Karte. Pakete liegen dort dauerhaft, alles andere nur, bis der Platz gebraucht wird. */
interface MapStorage {
    suspend fun packages(): Set<String>

    /** Übernimmt das Paket ganz oder gar nicht. */
    suspend fun import(file: File)

    suspend fun remove(name: String)

    /** Löscht alle Kacheln, die zu keinem Paket gehören. */
    suspend fun clearCache()

    /** Kacheln, die zu keinem Paket gehören, zeigt die Karte erst wieder, wenn der Server sie bestätigt hat. */
    suspend fun recheckCache()
}

/**
 * Verpackt die Callbacks von MapLibre. MapLibre arbeitet alle Aufträge der Reihe nach ab, auch die Kachelanfragen der
 * Karte. Aufrufen darf man es nur auf dem Haupt-Thread, die Arbeit läuft auf einem eigenen.
 */
class MapLibreStorage(
    context: Context,
) : MapStorage {
    private val offlineManager: OfflineManager

    init {
        MapLibre.setModuleProvider(PackageAwareModules())
        MapLibre.getInstance(context)
        offlineManager = OfflineManager.getInstance(context)
        // MapLibre merkt sich die Grenze nicht und beginnt nach jedem Start wieder bei 50 MB. Pakete zählen nicht mit.
        offlineManager.setMaximumAmbientCacheSize(MAP_CACHE_BYTES, null)
    }

    override suspend fun packages(): Set<String> = regions().map { it.name }.toSet()

    override suspend fun import(file: File) =
        suspendCancellableCoroutine { continuation ->
            offlineManager.mergeOfflineRegions(
                file.path,
                object : OfflineManager.MergeOfflineRegionsCallback {
                    override fun onMerge(offlineRegions: Array<OfflineRegion>?) = continuation.resume(Unit)

                    override fun onError(error: String) = continuation.fail(error)
                },
            )
        }

    override suspend fun remove(name: String) =
        regions().filter { it.name == name }.forEach { region ->
            suspendCancellableCoroutine { continuation ->
                region.delete(
                    object : OfflineRegion.OfflineRegionDeleteCallback {
                        override fun onDelete() = continuation.resume(Unit)

                        override fun onError(error: String) = continuation.fail(error)
                    },
                )
            }
        }

    override suspend fun clearCache() = suspendCancellableCoroutine { offlineManager.clearAmbientCache(callback(it)) }

    override suspend fun recheckCache() = suspendCancellableCoroutine { offlineManager.invalidateAmbientCache(callback(it)) }

    private suspend fun regions(): List<OfflineRegion> =
        suspendCancellableCoroutine { continuation ->
            offlineManager.listOfflineRegions(
                object : OfflineManager.ListOfflineRegionsCallback {
                    override fun onList(offlineRegions: Array<OfflineRegion>?) = continuation.resume(offlineRegions.orEmpty().toList())

                    override fun onError(error: String) = continuation.fail(error)
                },
            )
        }

    private fun callback(continuation: CancellableContinuation<Unit>) =
        object : OfflineManager.FileSourceCallback {
            override fun onSuccess() = continuation.resume(Unit)

            override fun onError(message: String) = continuation.fail(message)
        }

    private fun CancellableContinuation<*>.fail(message: String) = resumeWithException(IOException(message))

    private val OfflineRegion.name get() = metadata.decodeToString()
}
