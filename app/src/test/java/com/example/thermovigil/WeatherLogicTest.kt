
package com.example.thermovigil

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class WeatherLogicTest {

    private val date = LocalDate.of(2026, 11, 27)

    private fun period(
        temperature: Double? = 5.0,
        type: WeatherPeriodType = WeatherPeriodType.DAY
    ) = WeatherAlertPeriod(
        date = date,
        type = type,
        start = LocalDateTime.of(2026, 11, 27, 6, 0),
        end = LocalDateTime.of(2026, 11, 27, 18, 0),
        minimumTemperatureC = temperature
    )

    private fun modelForecast(
        model: WeatherModel,
        period: WeatherAlertPeriod
    ) = ModelPeriodForecast(model, period)

    // ---------------------------------------------------------
    // WeatherAnalyzer
    // ---------------------------------------------------------


    @Test
    fun consolidationCombinesOpenMeteoAndArome() {
        val date = LocalDate.of(2026, 12, 7)

        val forecasts = listOf(
            ModelPeriodForecast(
                model = WeatherModel.OPEN_METEO,
                period = WeatherAlertPeriod(
                    date = date,
                    type = WeatherPeriodType.NIGHT,
                    start = LocalDateTime.of(2026, 12, 6, 18, 0),
                    end = LocalDateTime.of(2026, 12, 7, 8, 0),
                    minimumTemperatureC = 3.0
                )
            ),
            ModelPeriodForecast(
                model = WeatherModel.AROME,
                period = WeatherAlertPeriod(
                    date = date,
                    type = WeatherPeriodType.NIGHT,
                    start = LocalDateTime.of(2026, 12, 6, 18, 0),
                    end = LocalDateTime.of(2026, 12, 7, 8, 0),
                    minimumTemperatureC = 5.0
                )
            )
        )

        val result = WeatherSources.consolidate(
            forecasts = forecasts,
            thresholdC = 4.0f
        )

        assertEquals(1, result.size)
        assertEquals(3.0, result[0].minimumTemperatureC!!, 0.001)
        assertEquals(1, result[0].modelsBelowThreshold)
        assertEquals(2, result[0].totalModels)
        assertTrue(result[0].alertRequired)
    }

    @Test
    fun consolidationUsesMostUnfavorableModelRegardlessOfOrder() {
        val date = LocalDate.of(2026, 12, 7)

        val forecasts = listOf(
            ModelPeriodForecast(
                model = WeatherModel.AROME,
                period = WeatherAlertPeriod(
                    date = date,
                    type = WeatherPeriodType.NIGHT,
                    start = LocalDateTime.of(2026, 12, 6, 18, 0),
                    end = LocalDateTime.of(2026, 12, 7, 8, 0),
                    minimumTemperatureC = 3.0
                )
            ),
            ModelPeriodForecast(
                model = WeatherModel.OPEN_METEO,
                period = WeatherAlertPeriod(
                    date = date,
                    type = WeatherPeriodType.NIGHT,
                    start = LocalDateTime.of(2026, 12, 6, 18, 0),
                    end = LocalDateTime.of(2026, 12, 7, 8, 0),
                    minimumTemperatureC = 5.0
                )
            )
        )

        val result = WeatherSources.consolidate(
            forecasts = forecasts,
            thresholdC = 4.0f
        )

        assertEquals(1, result.size)
        assertEquals(3.0, result[0].minimumTemperatureC!!, 0.001)
        assertEquals(1, result[0].modelsBelowThreshold)
        assertEquals(2, result[0].totalModels)
        assertTrue(result[0].alertRequired)
    }

    @Test
    fun consolidationDoesNotAlertWhenBothModelsAreAboveThreshold() {
        val date = LocalDate.of(2026, 12, 7)

        val forecasts = listOf(
            ModelPeriodForecast(
                model = WeatherModel.OPEN_METEO,
                period = WeatherAlertPeriod(
                    date = date,
                    type = WeatherPeriodType.NIGHT,
                    start = LocalDateTime.of(2026, 12, 6, 18, 0),
                    end = LocalDateTime.of(2026, 12, 7, 8, 0),
                    minimumTemperatureC = 5.0
                )
            ),
            ModelPeriodForecast(
                model = WeatherModel.AROME,
                period = WeatherAlertPeriod(
                    date = date,
                    type = WeatherPeriodType.NIGHT,
                    start = LocalDateTime.of(2026, 12, 6, 18, 0),
                    end = LocalDateTime.of(2026, 12, 7, 8, 0),
                    minimumTemperatureC = 6.0
                )
            )
        )

        val result = WeatherSources.consolidate(
            forecasts = forecasts,
            thresholdC = 4.0f
        )

        assertEquals(1, result.size)
        assertEquals(5.0, result[0].minimumTemperatureC!!, 0.001)
        assertEquals(0, result[0].modelsBelowThreshold)
        assertEquals(2, result[0].totalModels)
        assertFalse(result[0].alertRequired)
    }

    @Test
    fun analyzerCreatesDayAndNightPeriods() {
        val forecast = WeatherForecast(
            timezone = "Europe/Paris",
            hours = listOf(
                WeatherHour("2026-11-27T05:00", 2.0),
                WeatherHour("2026-11-27T06:00", 8.0),
                WeatherHour("2026-11-27T12:00", 4.0),
                WeatherHour("2026-11-27T18:00", 3.0),
                WeatherHour("2026-11-28T00:00", -1.0),
                WeatherHour("2026-11-28T06:00", 2.0)
            ),
            sunTimes = listOf(
                WeatherSunTimes(
                    "2026-11-27",
                    "2026-11-27T06:00",
                    "2026-11-27T18:00"
                ),
                WeatherSunTimes(
                    "2026-11-28",
                    "2026-11-28T06:00",
                    "2026-11-28T18:00"
                )
            )
        )

        val results = WeatherAnalyzer.analyze(forecast)

        assertEquals(3, results.size)

        val day = results.first { it.type == WeatherPeriodType.DAY }
        assertEquals(4.0, day.minimumTemperatureC!!, 0.001)

        val night = results.first { it.type == WeatherPeriodType.NIGHT }
        assertEquals(-1.0, night.minimumTemperatureC!!, 0.001)
    }

    @Test
    fun analyzerIgnoresInvalidHourlyDates() {
        val forecast = WeatherForecast(
            timezone = "Europe/Paris",
            hours = listOf(
                WeatherHour("date-invalide", 2.0),
                WeatherHour("2026-11-27T12:00", 5.0)
            ),
            sunTimes = listOf(
                WeatherSunTimes(
                    "2026-11-27",
                    "2026-11-27T06:00",
                    "2026-11-27T18:00"
                )
            )
        )

        val results = WeatherAnalyzer.analyze(forecast)

        assertEquals(1, results.size)
        assertEquals(5.0, results.first().minimumTemperatureC!!, 0.001)
    }

    // ---------------------------------------------------------
    // WeatherSources.consolidate : température
    // ---------------------------------------------------------

    @Test
    fun noTemperatureAlertWhenForecastIsAboveThreshold() {
        val forecasts = listOf(
            modelForecast(WeatherModel.OPEN_METEO, period(temperature = 5.0))
        )

        val result = WeatherSources.consolidate(
            forecasts,
            thresholdC = 3f
        ).single()

        assertFalse(result.alertRequired)
        assertEquals(0, result.modelsBelowThreshold)
    }

    @Test
    fun temperatureEqualToThresholdDoesNotTriggerAlert() {
        val forecasts = listOf(
            modelForecast(WeatherModel.OPEN_METEO, period(temperature = 3.0))
        )

        val result = WeatherSources.consolidate(
            forecasts,
            thresholdC = 3f
        ).single()

        assertFalse(result.alertRequired)
        assertEquals(0, result.modelsBelowThreshold)
    }

    @Test
    fun alertIsTriggeredWhenForecastBecomesUnfavorable() {
        val favorableForecast = listOf(
            modelForecast(WeatherModel.OPEN_METEO, period(temperature = 5.0))
        )

        val unfavorableForecast = listOf(
            modelForecast(WeatherModel.OPEN_METEO, period(temperature = 2.0))
        )

        val firstResult = WeatherSources.consolidate(
            favorableForecast,
            thresholdC = 3f
        ).single()

        val secondResult = WeatherSources.consolidate(
            unfavorableForecast,
            thresholdC = 3f
        ).single()

        assertFalse(firstResult.alertRequired)
        assertTrue(secondResult.alertRequired)
        assertEquals(1, secondResult.modelsBelowThreshold)
    }

    // ---------------------------------------------------------
    // Consolidation de plusieurs modèles
    // ---------------------------------------------------------

    @Test
    fun consolidationCountsModelsAndUsesMostUnfavorableTemperature() {
        val forecasts = listOf(
            modelForecast(
                WeatherModel.OPEN_METEO,
                period(temperature = 5.0)
            ),
            modelForecast(
                WeatherModel.AROME,
                period(temperature = 1.0)
            ),
            modelForecast(
                WeatherModel.ARPEGE,
                period(temperature = 4.0)
            )
        )

        val result = WeatherSources.consolidate(
            forecasts,
            thresholdC = 3f
        ).single()

        assertEquals(3, result.totalModels)
        assertEquals(1, result.modelsBelowThreshold)
        assertEquals(1.0, result.minimumTemperatureC!!, 0.001)
        assertTrue(result.alertRequired)
    }

    @Test
    fun duplicateEntriesForSameModelAreCountedOnlyOnce() {
        val forecasts = listOf(
            modelForecast(
                WeatherModel.OPEN_METEO,
                period(temperature = 5.0)
            ),
            modelForecast(
                WeatherModel.OPEN_METEO,
                period(temperature = 1.0)
            )
        )

        val result = WeatherSources.consolidate(
            forecasts,
            thresholdC = 3f
        ).single()

        assertEquals(1, result.totalModels)
        assertFalse(result.alertRequired)
    }

    // ---------------------------------------------------------
    // Analyse des périodes jour / nuit
    // ---------------------------------------------------------

    @Test
    fun analyzerAssignsSunsetHourToNightPeriod() {
        val forecast = WeatherForecast(
            timezone = "Europe/Paris",
            hours = listOf(
                WeatherHour("2026-11-27T17:00", 5.0),
                WeatherHour("2026-11-27T18:00", 2.0),
                WeatherHour("2026-11-27T19:00", 1.0)
            ),
            sunTimes = listOf(
                WeatherSunTimes(
                    "2026-11-27",
                    "2026-11-27T06:00",
                    "2026-11-27T18:00"
                ),
                WeatherSunTimes(
                    "2026-11-28",
                    "2026-11-28T06:00",
                    "2026-11-28T18:00"
                )
            )
        )

        val results = WeatherAnalyzer.analyze(forecast)

        val day = results.first { it.type == WeatherPeriodType.DAY }
        val night = results.first { it.type == WeatherPeriodType.NIGHT }

        assertEquals(5.0, day.minimumTemperatureC!!, 0.001)
        assertEquals(1.0, night.minimumTemperatureC!!, 0.001)
    }

    @Test
    fun analyzerCreatesPartialNightPeriodWithoutNextSunrise() {
        val forecast = WeatherForecast(
            timezone = "Europe/Paris",
            hours = listOf(
                WeatherHour("2026-11-27T12:00", 5.0),
                WeatherHour("2026-11-27T19:00", 2.0),
                WeatherHour("2026-11-28T00:00", 1.0)
            ),
            sunTimes = listOf(
                WeatherSunTimes(
                    "2026-11-27",
                    "2026-11-27T06:00",
                    "2026-11-27T18:00"
                )
            )
        )

        val results = WeatherAnalyzer.analyze(forecast)

        assertEquals(2, results.size)

        val night = results.single {
            it.type == WeatherPeriodType.NIGHT
        }

        assertEquals(1.0, night.minimumTemperatureC!!, 0.001)

        assertEquals(
            LocalDateTime.of(2026, 11, 28, 1, 0),
            night.end
        )
    }
}
