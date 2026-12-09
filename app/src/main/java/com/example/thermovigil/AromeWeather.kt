
package com.example.thermovigil

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.*

class MeteoFranceHttpException(
    val statusCode: Int,
    message: String
) : IOException(message)

object AromeWeatherRepository {

    private const val BASE_URL =
        "https://public-api.meteofrance.fr/public/arome/1.0"

    private const val WMS_SERVICE =
        "$BASE_URL/wms/MF-NWP-HIGHRES-AROME-001-FRANCE-WMS"

    private const val WCS_SERVICE =
        "$BASE_URL/wcs/MF-NWP-HIGHRES-AROME-001-FRANCE-WCS"

    private const val COVERAGE_PARAMETER =
        "TEMPERATURE__SPECIFIC_HEIGHT_LEVEL_ABOVE_GROUND"

    private val zone = ZoneId.of("Europe/Paris")

    private val utcFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
            .withZone(ZoneOffset.UTC)

    private val localFormatter =
        DateTimeFormatter.ISO_LOCAL_DATE_TIME

    /**
     * Récupère les prévisions AROME pour un point géographique.
     *
     * Les températures sont converties de Kelvin en Celsius.
     * Les horaires UTC sont convertis en heure locale française.
     */
    suspend fun getForecast(
        latitude: Double,
        longitude: Double,
        forecastHours: Int
    ): WeatherForecast = withContext(Dispatchers.IO) {

        require(latitude in -90.0..90.0)
        require(longitude in -180.0..180.0)

        // 1. Récupération du dernier cycle AROME
        val capabilities = request(
            "$WMS_SERVICE/GetCapabilities",
            listOf(
                "service" to "WMS",
                "version" to "1.3.0"
            )
        )

        val referenceTime = findLatestReferenceTime(capabilities)

        // Construction du CoverageId à partir du cycle
        val coverageId = "${COVERAGE_PARAMETER}___" +
                referenceTime.replace(":", ".")

        // 2. Description de la couverture
        val description = request(
            "$WCS_SERVICE/DescribeCoverage",
            listOf(
                "service" to "WCS",
                "version" to "2.0.1",
                "coverageID" to coverageId
            )
        )

        val (start, end) = extractTimeRange(description)

        if (end.isBefore(start)) {
            throw IOException("Intervalle temporel AROME invalide")
        }

        // 3. Détermination des échéances horaires disponibles
        val requestedHours = forecastHours.coerceIn(1, 72)

        val availableHours =
            Duration.between(start, end).toHours() + 1

        val numberOfHours = minOf(
            requestedHours.toLong(),
            availableHours
        ).toInt()

        val hours = mutableListOf<WeatherHour>()

        // 4. Extraction des températures pour chaque échéance
        for (index in 0 until numberOfHours) {

            val validTime = start.plusSeconds(index * 3600L)

            val xml = request(
                "$WCS_SERVICE/GetCoverage",
                listOf(
                    "service" to "WCS",
                    "version" to "2.0.1",
                    "coverageId" to coverageId,
                    "subset" to "time(${utcFormatter.format(validTime)})",
                    "subset" to "lat($latitude)",
                    "subset" to "long($longitude)",
                    "subset" to "height(2)",
                    "format" to "application/wmo-grib"
                )
            )

            val temperatureKelvin = extractTemperature(xml)

            val localTime = LocalDateTime.ofInstant(
                validTime,
                zone
            )

            hours.add(
                WeatherHour(
                    time = localTime.format(localFormatter),
                    temperatureC = temperatureKelvin - 273.15
                )
            )
        }

        // 5. Calcul des heures de lever et coucher du soleil
        val firstDate = start.atZone(zone).toLocalDate()
        val lastDate = start.plusSeconds(
            (numberOfHours - 1) * 3600L
        ).atZone(zone).toLocalDate()

        val sunTimes = generateSequence(firstDate) {
            it.plusDays(1)
        }
            .takeWhile { !it.isAfter(lastDate.plusDays(1)) }
            .map { date ->
                calculateSunTimes(date, latitude, longitude)
            }
            .toList()

        WeatherForecast(
            timezone = zone.id,
            hours = hours,
            sunTimes = sunTimes
        )
    }

    /**
     * Effectue une requête HTTP authentifiée auprès de Météo-France.
     */
    private suspend fun request(
        endpoint: String,
        parameters: List<Pair<String, String>>
    ): String {

        val query = parameters.joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value)}"
        }

        val url = URL("$endpoint?$query")

        val connection =
            url.openConnection() as HttpURLConnection

        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 20000
            connection.readTimeout = 30000

            connection.setRequestProperty(
                "Authorization",
                "Bearer ${MeteoFranceAuth.getAccessToken()}"
            )

            connection.setRequestProperty(
                "Accept",
                "application/xml, text/xml, */*"
            )

            val status = connection.responseCode

            val stream = if (status in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

            val response = stream?.bufferedReader()?.use {
                it.readText()
            } ?: ""

            if (status !in 200..299) {
                throw MeteoFranceHttpException(
                    statusCode = status,
                    message = "Erreur API AROME HTTP $status : $response"
                )
            }

            if (response.contains("<mw:fault") ||
                response.contains("<ExceptionReport")
            ) {
                throw IOException(
                    "Erreur retournée par AROME : $response"
                )
            }

            return response

        } finally {
            connection.disconnect()
        }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8")

    /**
     * Recherche la couche de température et sa dimension reference_time.
     */
    private fun findLatestReferenceTime(xml: String): String {

        val document = parseXml(xml)

        val layers = document.getElementsByTagName("Layer")

        for (index in 0 until layers.length) {

            val layer = layers.item(index) as? Element
                ?: continue

            val names = layer.getElementsByTagName("Name")

            if (names.length == 0) continue

            if (names.item(0).textContent.trim() !=
                COVERAGE_PARAMETER
            ) continue

            val dimensions =
                layer.getElementsByTagName("Dimension")

            for (dimensionIndex in 0 until dimensions.length) {

                val dimension =
                    dimensions.item(dimensionIndex) as? Element
                        ?: continue

                if (dimension.getAttribute("name") !=
                    "reference_time"
                ) continue

                val latest = dimension.textContent
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .maxOrNull()

                return latest
                    ?: throw IOException(
                        "Aucun cycle AROME disponible"
                    )
            }
        }

        throw IOException(
            "Couche AROME ou dimension reference_time absente"
        )
    }

    /**
     * Extrait les bornes temporelles de DescribeCoverage.
     */
    private fun extractTimeRange(
        xml: String
    ): Pair<Instant, Instant> {

        val document = parseXml(xml)

        val begin = findElementText(
            document.documentElement,
            "beginPosition"
        )

        val end = findElementText(
            document.documentElement,
            "endPosition"
        )

        return try {
            Instant.parse(begin) to Instant.parse(end)
        } catch (e: Exception) {
            throw IOException(
                "Bornes temporelles AROME invalides : $begin / $end",
                e
            )
        }
    }

    /**
     * Extrait la valeur numérique du tupleList GML.
     */
    private fun extractTemperature(xml: String): Double {

        val document = parseXml(xml)

        val tupleList = findElementText(
            document.documentElement,
            "tupleList"
        )

        val value = tupleList.trim()
            .split(Regex("\\s+"))
            .firstOrNull()
            ?.toDoubleOrNull()

        return value ?: throw IOException(
            "Température AROME absente ou invalide"
        )
    }

    private fun findElementText(
        parent: Element,
        localName: String
    ): String {

        val elements = parent.getElementsByTagName("*")

        for (index in 0 until elements.length) {

            val element = elements.item(index) as? Element
                ?: continue

            val name = element.localName
                ?: element.nodeName.substringAfter(":")

            if (name == localName) {
                return element.textContent.trim()
            }
        }

        throw IOException(
            "Élément XML absent : $localName"
        )
    }


    private fun parseXml(xml: String) =
        try {
            val factory = DocumentBuilderFactory.newInstance()

            factory.isNamespaceAware = true

            runCatching {
                factory.setFeature(
                    "http://apache.org/xml/features/disallow-doctype-decl",
                    true
                )
            }

            runCatching {
                factory.setFeature(
                    "http://xml.org/sax/features/external-general-entities",
                    false
                )
            }

            runCatching {
                factory.setFeature(
                    "http://xml.org/sax/features/external-parameter-entities",
                    false
                )
            }

            runCatching {
                factory.setXIncludeAware(false)
            }

            factory.isExpandEntityReferences = false

            factory.newDocumentBuilder().parse(
                xml.byteInputStream(Charsets.UTF_8)
            )

        } catch (e: Exception) {
            throw IOException(
                "Impossible de lire la réponse XML AROME",
                e
            )
        }

    /**
     * Calcule approximativement le lever et le coucher du soleil.
     * Algorithme solaire NOAA, suffisant pour découper les périodes.
     */
    internal fun calculateSunTimes(
        date: LocalDate,
        latitude: Double,
        longitude: Double
    ): WeatherSunTimes {

        val sunrise = calculateSolarEvent(
            date,
            latitude,
            longitude,
            sunrise = true
        )

        val sunset = calculateSolarEvent(
            date,
            latitude,
            longitude,
            sunrise = false
        )

        return WeatherSunTimes(
            date = date.toString(),
            sunrise = sunrise?.atZone(zone)
                ?.toLocalDateTime()
                ?.format(localFormatter),
            sunset = sunset?.atZone(zone)
                ?.toLocalDateTime()
                ?.format(localFormatter)
        )
    }

    private fun calculateSolarEvent(
        date: LocalDate,
        latitude: Double,
        longitude: Double,
        sunrise: Boolean
    ): Instant? {

        val day = date.dayOfYear
        val longitudeHour = longitude / 15.0

        val approximateTime = day +
                ((if (sunrise) 6.0 else 18.0) -
                        longitudeHour) / 24.0

        val meanAnomaly =
            0.9856 * approximateTime - 3.289

        var trueLongitude =
            meanAnomaly +
                    1.916 * sin(Math.toRadians(meanAnomaly)) +
                    0.020 * sin(2 * Math.toRadians(meanAnomaly)) +
                    282.634

        trueLongitude = normalizeDegrees(trueLongitude)

        var rightAscension = Math.toDegrees(
            atan(0.91764 * tan(Math.toRadians(trueLongitude)))
        )

        rightAscension = normalizeDegrees(rightAscension)

        val longitudeQuadrant =
            floor(trueLongitude / 90.0) * 90.0

        val rightAscensionQuadrant =
            floor(rightAscension / 90.0) * 90.0

        rightAscension +=
            longitudeQuadrant - rightAscensionQuadrant

        rightAscension /= 15.0

        val sinDeclination =
            0.39782 * sin(Math.toRadians(trueLongitude))

        val cosDeclination =
            cos(asin(sinDeclination))

        val latitudeRadians = Math.toRadians(latitude)

        val cosHourAngle = (
                cos(Math.toRadians(90.833)) -
                        sinDeclination * sin(latitudeRadians)
                ) / (
                cosDeclination * cos(latitudeRadians)
                )

        if (cosHourAngle !in -1.0..1.0) return null

        var hourAngle = Math.toDegrees(acos(cosHourAngle))

        if (sunrise) {
            hourAngle = 360.0 - hourAngle
        }

        hourAngle /= 15.0

        val localMeanTime =
            hourAngle + rightAscension -
                    0.06571 * approximateTime - 6.622

        var utcHour = localMeanTime - longitudeHour

        utcHour = ((utcHour % 24.0) + 24.0) % 24.0

        val seconds = (utcHour * 3600.0).roundToLong()

        return date.atStartOfDay()
            .toInstant(ZoneOffset.UTC)
            .plusSeconds(seconds)
    }

    private fun normalizeDegrees(value: Double): Double =
        ((value % 360.0) + 360.0) % 360.0
}
