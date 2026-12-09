
package com.example.thermovigil

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class AromeWeatherTest {

    @Test
    fun aromeForecastCanBeAnalyzedIntoDayAndNightPeriods() = runBlocking {

        val forecast = AromeWeatherRepository.getForecast(
            latitude = 43.7335,
            longitude = 1.6375,
            forecastHours = 48
        )

        val periods = WeatherAnalyzer.analyze(forecast)

        assertFalse(
            "Aucune période jour/nuit produite",
            periods.isEmpty()
        )

        val dayPeriods = periods.filter {
            it.type == WeatherPeriodType.DAY
        }

        val nightPeriods = periods.filter {
            it.type == WeatherPeriodType.NIGHT
        }

        assertFalse(
            "Aucune période diurne produite",
            dayPeriods.isEmpty()
        )

        assertFalse(
            "Aucune période nocturne produite",
            nightPeriods.isEmpty()
        )

        periods.forEach { period ->
            assertNotNull(
                "Température minimale absente pour ${period.date} (${period.type})",
                period.minimumTemperatureC
            )

            assertTrue(
                "Température minimale incohérente",
                period.minimumTemperatureC!! > -100.0
            )

            assertTrue(
                "Température minimale incohérente",
                period.minimumTemperatureC < 70.0
            )
        }

        println("Périodes analysées : ${periods.size}")

        periods.forEach { period ->
            println(
                "${period.date} - ${period.type} : " +
                        "${period.minimumTemperatureC} °C"
            )
        }
    }

    @Test
    fun canRetrieveAromeForecast() = runBlocking {

        val forecast = AromeWeatherRepository.getForecast(
            latitude = 43.7335,
            longitude = 1.6375,
            forecastHours = 24
        )

        assertFalse(
            "Aucune prévision horaire retournée",
            forecast.hours.isEmpty()
        )

        assertTrue(
            "Fuseau horaire incorrect",
            forecast.timezone == "Europe/Paris"
        )

        val temperatures = forecast.hours.mapNotNull {
            it.temperatureC
        }

        assertFalse(
            "Aucune température exploitable retournée",
            temperatures.isEmpty()
        )

        assertTrue(
            "Température minimale incohérente",
            temperatures.min() > -100.0
        )

        assertTrue(
            "Température maximale incohérente",
            temperatures.max() < 70.0
        )

        assertTrue(
            "Prévisions horaires insuffisantes : ${forecast.hours.size}",
            forecast.hours.size >= 20
        )

        forecast.hours.forEach { hour ->
            assertNotNull(
                "Horaire vide",
                hour.time.takeIf { it.isNotBlank() }
            )

            LocalDateTime.parse(
                hour.time,
                DateTimeFormatter.ISO_LOCAL_DATE_TIME
            )
        }

        println("Fuseau horaire : ${forecast.timezone}")
        println("Nombre d'heures : ${forecast.hours.size}")
        println("Première prévision : ${forecast.hours.first()}")
        println("Dernière prévision : ${forecast.hours.last()}")
        println("Température minimale : ${temperatures.min()} °C")
        println("Température maximale : ${temperatures.max()} °C")
    }

}
