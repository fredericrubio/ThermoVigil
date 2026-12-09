
package com.example.thermovigil

import android.util.Log
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class WeatherPeriodType {
    DAY,
    NIGHT
}

data class WeatherAlertPeriod(
    val date: LocalDate,
    val type: WeatherPeriodType,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val minimumTemperatureC: Double?
) {
    fun requiresAlert(thresholdC: Float): Boolean =
        minimumTemperatureC?.let { it < thresholdC } == true
}

object WeatherAnalyzer {

    private const val TAG = "TV-ANALYSE"
    private val formatter = DateTimeFormatter.ISO_LOCAL_DATE_TIME

    fun analyze(forecast: WeatherForecast): List<WeatherAlertPeriod> {

        val zone = runCatching {
            ZoneId.of(forecast.timezone)
        }.getOrDefault(ZoneId.systemDefault())

        val now = LocalDateTime.now(zone)

        val hourlyData = forecast.hours.mapNotNull { hour ->
            val time = parseDateTime(hour.time) ?: return@mapNotNull null
            time to hour
        }

        val firstAvailableTime = hourlyData.minOfOrNull { it.first }
        val lastAvailableTime = hourlyData.maxOfOrNull { it.first }

        Log.d(
            TAG,
            "Données horaires : ${hourlyData.size} relevés, " +
                    "$firstAvailableTime → $lastAvailableTime ; maintenant=$now"
        )

        val solarDays = forecast.sunTimes.mapNotNull { solar ->
            val date = runCatching {
                LocalDate.parse(solar.date)
            }.getOrNull() ?: return@mapNotNull null

            val sunrise = solar.sunrise?.let { parseDateTime(it) }
            val sunset = solar.sunset?.let { parseDateTime(it) }

            SolarDay(date, sunrise, sunset)
        }.sortedBy { it.date }

        Log.d(TAG, "Jours solaires disponibles : ${solarDays.size}")

        val results = mutableListOf<WeatherAlertPeriod>()

        for (index in solarDays.indices) {
            val current = solarDays[index]

            val sunrise = current.sunrise
            val sunset = current.sunset

            if (sunrise != null && sunset != null && sunrise < sunset) {
                createPeriod(
                    date = current.date,
                    type = WeatherPeriodType.DAY,
                    start = sunrise,
                    end = sunset,
                    hourlyData = hourlyData
                )?.let(results::add)
            }

            val nextSunrise = solarDays
                .getOrNull(index + 1)
                ?.sunrise

            val nightEnd = nextSunrise ?: lastAvailableTime?.plusHours(1)

            Log.d(
                TAG,
                "Nuit ${current.date} : coucher=$sunset, " +
                        "prochain lever=$nextSunrise, fin retenue=$nightEnd"
            )

            if (sunset != null && nightEnd != null && sunset < nightEnd) {
                createPeriod(
                    date = current.date,
                    type = WeatherPeriodType.NIGHT,
                    start = sunset,
                    end = nightEnd,
                    hourlyData = hourlyData
                )?.let(results::add)
            }
        }

        val selectedPeriods = results
            .filter { it.end.isAfter(now) }
            .groupBy { it.type }
            .values
            .mapNotNull { periods ->
                periods.minByOrNull { it.start }
            }
            .sortedBy { it.start }

        Log.d(
            TAG,
            "Résultat : ${results.size} période(s) construites, " +
                    "${selectedPeriods.size} retenue(s) : " +
                    selectedPeriods.joinToString { "${it.type}/${it.date}" }
        )

        return selectedPeriods
    }

    private fun createPeriod(
        date: LocalDate,
        type: WeatherPeriodType,
        start: LocalDateTime,
        end: LocalDateTime,
        hourlyData: List<Pair<LocalDateTime, WeatherHour>>
    ): WeatherAlertPeriod? {

        val samples = hourlyData.filter { (time, _) ->
            !time.isBefore(start) && time.isBefore(end)
        }

        if (samples.isEmpty()) {
            Log.d(
                TAG,
                "$type $date ignorée : aucun relevé entre $start et $end"
            )
            return null
        }

        val temperatures = samples.mapNotNull {
            it.second.temperatureC
        }

        val minimum = temperatures.minOrNull()

        Log.d(
            TAG,
            "$type $date : ${samples.size} relevé(s), " +
                    "${temperatures.size} température(s), minimum=$minimum °C"
        )

        return WeatherAlertPeriod(
            date = date,
            type = type,
            start = start,
            end = end,
            minimumTemperatureC = minimum
        )
    }

    private fun parseDateTime(value: String): LocalDateTime? {
        return runCatching {
            LocalDateTime.parse(value, formatter)
        }.getOrNull()
    }

    private data class SolarDay(
        val date: LocalDate,
        val sunrise: LocalDateTime?,
        val sunset: LocalDateTime?
    )
}
