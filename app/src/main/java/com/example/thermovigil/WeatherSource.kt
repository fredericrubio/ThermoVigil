
package com.example.thermovigil

import android.util.Log
import java.time.LocalDate

enum class WeatherModel {
    OPEN_METEO,
    AROME,
    ARPEGE,
    ECMWF
}

data class ModelPeriodForecast(
    val model: WeatherModel,
    val period: WeatherAlertPeriod
)

data class ConsolidatedWeatherAlert(
    val date: LocalDate,
    val type: WeatherPeriodType,
    val thresholdC: Float,
    val temperaturesByModel: Map<WeatherModel, Double>,
    val minimumTemperatureC: Double?,
    val modelsBelowThreshold: Int,
    val totalModels: Int,
    val alertRequired: Boolean
)

object WeatherSources {

    private const val TAG_AROME = "TV-AROME"
    private const val TAG_OPEN_METEO = "TV-OPENMETEO"

    private const val TAG_ARPEGE = "TV-ARPEGE"
    suspend fun fetchForecasts(settings: AppSettings): List<ModelPeriodForecast> {
        Log.i("TV-ANALYSE", "fetchForecasts appelée : arpege=${settings.arpege}")

        val latitude = settings.latitude
            ?: throw IllegalStateException("Latitude non définie")
        val longitude = settings.longitude
            ?: throw IllegalStateException("Longitude non définie")

        val forecasts = mutableListOf<ModelPeriodForecast>()

        if (settings.openMeteo) {
            Log.i(TAG_OPEN_METEO, "Récupération des prévisions.")

            try {
                val forecast = WeatherRepository.getForecast(
                    latitude = latitude,
                    longitude = longitude,
                    forecastHours = settings.forecastHours
                )
                addPeriods(forecasts, WeatherModel.OPEN_METEO, forecast, settings)
            } catch (exception: Exception) {
                Log.e(TAG_OPEN_METEO, "Échec de récupération ou d'analyse.", exception)
                throw exception
            }
        }

        if (settings.arome) {
            Log.i(TAG_AROME, "Récupération des prévisions.")

            try {
                val forecast = AromeWeatherRepository.getForecast(
                    latitude = latitude,
                    longitude = longitude,
                    forecastHours = settings.forecastHours
                )
                addPeriods(forecasts, WeatherModel.AROME, forecast, settings)
            } catch (exception: Exception) {
                Log.e(TAG_AROME, "Échec de récupération ou d'analyse.", exception)
                throw exception
            }
        }

        if (settings.arpege) {
            Log.i(TAG_ARPEGE, "Récupération des prévisions.")

            try {
                val forecast = ArpegeWeatherRepository.getForecast(
                    latitude = latitude,
                    longitude = longitude,
                    forecastHours = settings.forecastHours
                )
                addPeriods(forecasts, WeatherModel.ARPEGE, forecast, settings)
            } catch (exception: Exception) {
                Log.e(TAG_ARPEGE, "Échec de récupération ou d'analyse.", exception)
                throw exception
            }
        }

        Log.i("TV-ANALYSE", "Total : ${forecasts.size} prévision(s) de période.")
        return forecasts
    }

    private fun addPeriods(
        forecasts: MutableList<ModelPeriodForecast>,
        model: WeatherModel,
        forecast: WeatherForecast,
        settings: AppSettings
    ) {
        val periods = WeatherAnalyzer.analyze(forecast).filter { period ->
            when (period.type) {
                WeatherPeriodType.DAY -> settings.dayAlerts
                WeatherPeriodType.NIGHT -> settings.nightAlerts
            }
        }

        val tag = when (model) {
            WeatherModel.AROME -> TAG_AROME
            WeatherModel.OPEN_METEO -> TAG_OPEN_METEO
            WeatherModel.ARPEGE -> TAG_ARPEGE
            else -> "TV-ANALYSE"
        }

        Log.i(tag, "${periods.size} période(s) retenue(s) après analyse.")

        periods.forEach { period ->
            forecasts.add(ModelPeriodForecast(model, period))

            Log.d(
                tag,
                "${period.type} ${period.date} : " +
                        "${period.start} → ${period.end}, " +
                        "minimum=${period.minimumTemperatureC} °C"
            )
        }

        if (periods.isEmpty()) {
            Log.w(tag, "Aucune période exploitable après analyse.")
        }
    }

    fun consolidate(
        forecasts: List<ModelPeriodForecast>,
        thresholdC: Float
    ): List<ConsolidatedWeatherAlert> {
        return forecasts
            .groupBy { it.period.date to it.period.type }
            .map { (key, entries) ->
                val temperaturesByModel = entries
                    .distinctBy { it.model }
                    .mapNotNull { entry ->
                        entry.period.minimumTemperatureC?.let {
                            entry.model to it
                        }
                    }
                    .toMap()

                val modelsBelowThreshold =
                    temperaturesByModel.values.count { it < thresholdC }

                ConsolidatedWeatherAlert(
                    date = key.first,
                    type = key.second,
                    thresholdC = thresholdC,
                    temperaturesByModel = temperaturesByModel,
                    minimumTemperatureC = temperaturesByModel.values.minOrNull(),
                    modelsBelowThreshold = modelsBelowThreshold,
                    totalModels = temperaturesByModel.size,
                    alertRequired = modelsBelowThreshold > 0
                )
            }
            .sortedWith(
                compareBy<ConsolidatedWeatherAlert> { it.date }
                    .thenBy { it.type }
            )
    }
}
