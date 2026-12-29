package io.github.stephanullmann.wradar.data

import org.junit.Assert.assertEquals
import org.junit.Test
import org.maplibre.android.LibraryLoaderProvider
import org.maplibre.android.ModuleProvider
import org.maplibre.android.http.HttpRequest
import org.maplibre.android.http.HttpResponder
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

class PackageRequestTest {
    private val requested = mutableListOf<String?>()
    private val answers = mutableListOf<String>()

    private val network =
        object : HttpRequest {
            override fun executeRequest(
                httpRequest: HttpResponder,
                nativePtr: Long,
                resourceUrl: String?,
                dataRange: String?,
                etag: String?,
                modified: String?,
                offlineUsage: Boolean,
            ) {
                requested += resourceUrl
            }

            override fun cancelRequest() = Unit
        }

    private val responder =
        object : HttpResponder {
            override fun onResponse(
                responseCode: Int,
                eTag: String?,
                lastModified: String?,
                cacheControl: String?,
                expires: String?,
                retryAfter: String?,
                xRateLimitReset: String?,
                body: ByteArray?,
            ) {
                answers += "$responseCode $cacheControl"
            }

            override fun handleFailure(
                type: Int,
                errorMessage: String?,
            ) {
                answers += "failure"
            }
        }

    private fun request(
        etag: String = "",
        modified: String = "",
    ) = PackageRequest(network).executeRequest(responder, 1, "tile", "", etag, modified, false)

    /** So schreibt MapLibre das Datum, das `tools/build_map_package.py` in die Kacheln des ersten Pakets einträgt. */
    private val packageDate by lazy {
        val script = File("../tools/build_map_package.py").readText()
        val seconds = Regex("FIRST_MODIFIED = (\\d+)").find(script)!!.groupValues[1].toLong()
        DateTimeFormatter
            .ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
            .withZone(ZoneOffset.UTC)
            .format(Instant.ofEpochSecond(seconds))
    }

    @Test
    fun `a tile of the package is confirmed without asking the server`() {
        request(modified = packageDate)
        assertEquals(emptyList<String>(), requested)
        assertEquals(listOf("304 max-age=2000000000"), answers)
    }

    @Test
    fun `a tile of a newer package carries a later date and is confirmed too`() {
        request(modified = "Wed, 06 Jan 2100 00:00:00 GMT")
        request(modified = "Tue, 01 Mar 2101 00:00:00 GMT")
        assertEquals(emptyList<String>(), requested)
        assertEquals(2, answers.size)
    }

    @Test
    fun `every other tile is requested from the server`() {
        request()
        request(modified = "Sun, 27 Dec 2026 08:00:01 GMT")
        request(etag = "\"abc\"")
        assertEquals(listOf("tile", "tile", "tile"), requested)
        assertEquals(emptyList<String>(), answers)
    }

    @Test
    fun `the module provider wraps requests to keep package tiles offline`() {
        val default =
            object : ModuleProvider {
                override fun createHttpRequest() = network

                override fun createLibraryLoaderProvider(): LibraryLoaderProvider = error("unbenutzt")
            }
        PackageAwareModules(default).createHttpRequest().executeRequest(responder, 1, "tile", "", "", packageDate, false)
        assertEquals(emptyList<String>(), requested)
        assertEquals(listOf("304 max-age=2000000000"), answers)
    }
}
