package io.github.stephanullmann.wradar.data

import org.xml.sax.Attributes
import org.xml.sax.SAXException
import org.xml.sax.ext.DefaultHandler2
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import kotlin.math.roundToInt

/** Was der DWD für eine volle Stunde vorhersagt. Fehlt dort ein Wert, ist er null. */
data class ForecastHour(
    val time: Instant,
    val celsius: Int?,
    /** Die Wetterlage nach der Codetabelle des DWD. */
    val code: Int?,
    /** Wie viel Prozent des Himmels bedeckt sind. */
    val cloudCover: Double?,
)

/** Die Vorhersage für einen Ort. Berechnet hat der DWD sie zum Zeitpunkt [run]. */
class Forecast(
    val run: Instant,
    val hours: List<ForecastHour>,
) {
    /**
     * Die volle Stunde, die [time] am nächsten liegt, um halb die spätere. Eine neue Vorhersage beginnt manchmal erst
     * danach, dann genügt ihre erste Stunde, wenn sie höchstens eine Stunde entfernt ist.
     */
    fun hourAt(time: Instant): ForecastHour? {
        val fullHour = Instant.ofEpochSecond((time.epochSecond + 1800).floorDiv(3600L) * 3600)
        return hours.find { it.time == fullHour }
            ?: hours.firstOrNull()?.takeIf { it.time > time && it.time <= time + Duration.ofHours(1) }
    }
}

/** Mehr als das Zehnfache einer echten Datei. Eine kleine ZIP-Datei könnte sonst den ganzen Speicher füllen. */
private const val MAX_KML_BYTES = 4_000_000

/** Liest eine KMZ-Datei von MOSMIX, also XML in einem ZIP. Wirft eine IOException, wenn sie unbrauchbar ist. */
internal fun readForecast(kmz: ZipInputStream): Forecast =
    try {
        requireNotNull(kmz.nextEntry)
        val kml = kmz.readNBytes(MAX_KML_BYTES + 1)
        require(kml.size <= MAX_KML_BYTES)
        val handler = MosmixHandler()
        SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().run {
            setProperty("http://xml.org/sax/properties/lexical-handler", handler)
            parse(kml.inputStream(), handler)
        }
        handler.forecast()
    } catch (e: SAXException) {
        throw IOException("Die Vorhersage ist kein gültiges XML", e)
    } catch (e: RuntimeException) {
        throw IOException("Die Vorhersage ist nicht lesbar", e)
    }

private class MosmixHandler : DefaultHandler2() {
    private val text = StringBuilder()
    private var run: Instant? = null
    private val times = mutableListOf<Instant>()
    private var element: String? = null
    private val values = mutableMapOf<String?, List<Double?>>()

    fun forecast(): Forecast {
        val temperatures = valuesOf("TTT")
        val codes = valuesOf("ww")
        val cloudCovers = valuesOf("Neff")
        val hours =
            times.mapIndexed { index, time ->
                // Die Grenzen halten auch Unsinn fern, der sich nicht runden lässt.
                val kelvin = temperatures[index]?.takeIf { it in 173.0..333.0 }
                // In Hundertsteln gerechnet, sonst wird aus 280,65 K einmal 7 und einmal 8 °C.
                val celsius = kelvin?.let { (((it * 100).roundToInt() - 27_315) / 100.0).roundToInt() }
                // NaN.toInt() wäre 0 und damit ein gültiger Code des DWD.
                val code = codes[index]?.takeIf { it in 0.0..99.0 }?.roundToInt()
                ForecastHour(time, celsius, code, cloudCovers[index]?.takeIf { it in 0.0..100.0 })
            }
        require(hours.isNotEmpty())
        return Forecast(requireNotNull(run), hours)
    }

    /** Je Stunde ein Wert. Mit einer anderen Anzahl gehörten die Werte zu falschen Stunden. */
    private fun valuesOf(element: String): List<Double?> = (values[element] ?: times.map { null }).also { require(it.size == times.size) }

    /** Der DWD braucht keine Dokumenttypen. Über sie ließen sich fremde Dateien und Adressen einbinden. */
    override fun startDTD(
        name: String?,
        publicId: String?,
        systemId: String?,
    ): Unit = throw SAXException("DOCTYPE ist nicht erlaubt")

    override fun startElement(
        uri: String,
        localName: String,
        qName: String,
        attributes: Attributes,
    ) {
        text.setLength(0)
        if (uri == DWD && localName == "Forecast") element = attributes.getValue(DWD, "elementName")
    }

    override fun characters(
        characters: CharArray,
        start: Int,
        length: Int,
    ) {
        text.append(characters, start, length)
    }

    override fun endElement(
        uri: String,
        localName: String,
        qName: String,
    ) {
        if (uri != DWD) return
        when (localName) {
            "IssueTime" -> run = Instant.parse(text.trim())
            "TimeStep" -> times += Instant.parse(text.trim())
            // Ein fehlender Wert ist ein Strich.
            "value" -> if (element in NEEDED) values[element] = text.trim().split(Regex("\\s+")).map { it.toDoubleOrNull() }
            "Forecast" -> element = null
        }
    }

    private companion object {
        const val DWD = "https://opendata.dwd.de/weather/lib/pointforecast_dwd_extension_V1_0.xsd"
        val NEEDED = setOf("TTT", "ww", "Neff")
    }
}
