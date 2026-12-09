
package com.example.thermovigil

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.xml.parsers.DocumentBuilderFactory

object ArpegeWeatherRepository {

    private const val BASE_URL =
        "https://public-api.meteofrance.fr/public/arpege/1.0"

    private const val WMS_SERVICE =
        "$BASE_URL/wms/MF-NWP-GLOBAL-ARPEGE-01-EUROPE-WMS"

    private const val WCS_SERVICE =
        "$BASE_URL/wcs/MF-NWP-GLOBAL-ARPEGE-01-EUROPE-WCS"

    private const val COVERAGE_PARAMETER =
        "TEMPERATURE__SPECIFIC_HEIGHT_LEVEL_ABOVE_GROUND"

    private const val TAG = "TV-ARPEGE"

    private val zone = ZoneId.of("Europe/Paris")

    private val utcFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
            .withZone(ZoneOffset.UTC)

    private val localFormatter =
        DateTimeFormatter.ISO_LOCAL_DATE_TIME

    suspend fun getForecast(
        latitude: Double,
        longitude: Double,
        forecastHours: Int
    ): WeatherForecast = withContext(Dispatchers.IO) {

        require(latitude in -90.0..90.0)
        require(longitude in -180.0..180.0)

        // 1. Récupération du dernier cycle ARPEGE
        val capabilities = request(
            "$WMS_SERVICE/GetCapabilities",
            listOf(
                "service" to "WMS",
                "version" to "1.3.0"
            )
        )

        val referenceTime = findLatestReferenceTime(capabilities)

        val coverageId =
            "${COVERAGE_PARAMETER}___" +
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
            throw IOException("Intervalle temporel ARPEGE invalide")
        }

        // 3. Détermination des échéances horaires
        val requestedHours = forecastHours.coerceIn(1, 103)

        val availableHours =
            Duration.between(start, end).toHours() + 1

        val numberOfHours = minOf(
            requestedHours.toLong(),
            availableHours
        ).toInt()

        val hours = mutableListOf<WeatherHour>()

        // 4. Récupération des températures
        for (index in 0 until numberOfHours) {

            val validTime = start.plusSeconds(index * 3600L)

            val xml = request(
                "$WCS_SERVICE/GetCoverage",
                listOf(
                    "service" to "WCS",
                    "version" to "2.0.1",
                    "coverageId" to coverageId,
                    "subset" to "time(${utcFormatter.format(validTime)})",
                    "subset" to "height(2)",
                    "subset" to "long($longitude)",
                    "subset" to "lat($latitude)",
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
                AromeWeatherRepository.calculateSunTimes(
                    date,
                    latitude,
                    longitude
                )
            }
            .toList()

        WeatherForecast(
            timezone = zone.id,
            hours = hours,
            sunTimes = sunTimes
        )
    }

    private suspend fun request(
        endpoint: String,
        parameters: List<Pair<String, String>>
    ): String {

        val query = parameters.joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value)}"
        }

        val url = URL("$endpoint?$query")
        val connection = url.openConnection() as HttpURLConnection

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
                    message = "Erreur API ARPEGE HTTP $status : $response"
                )
            }

            if (response.contains("<mw:fault") ||
                response.contains("<ExceptionReport")
            ) {
                throw IOException("Erreur retournée par ARPEGE : $response")
            }

            return response

        } finally {
            connection.disconnect()
        }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8")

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

            val dimensions = layer.getElementsByTagName("Dimension")

            for (dimensionIndex in 0 until dimensions.length) {

                val dimension =
                    dimensions.item(dimensionIndex) as? Element
                        ?: continue

                if (dimension.getAttribute("name") != "reference_time") {
                    continue
                }

                val latest = dimension.textContent
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .maxOrNull()

                return latest ?: throw IOException(
                    "Aucun cycle ARPEGE disponible"
                )
            }
        }

        throw IOException(
            "Couche ARPEGE ou dimension reference_time absente"
        )
    }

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
                "Bornes temporelles ARPEGE invalides : $begin / $end",
                e
            )
        }
    }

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
            "Température ARPEGE absente ou invalide"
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

        throw IOException("Élément XML absent : $localName")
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
                "Impossible de lire la réponse XML ARPEGE",
                e
            )
        }
}
