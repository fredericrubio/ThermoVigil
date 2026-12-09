
package com.example.thermovigil

import com.google.gson.annotations.SerializedName
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query
import java.io.IOException

// Données météo horaires exploitées par l'application
data class WeatherHour(
    val time: String,
    val temperatureC: Double?,
    val windSpeedKmh: Double? = null,
    val windDirectionDegrees: Double? = null,
    val windGustsKmh: Double? = null
)

// Informations astronomiques par journée
data class WeatherSunTimes(
    val date: String,
    val sunrise: String?,
    val sunset: String?
)

// Prévisions météo exploitables par l'application
data class WeatherForecast(
    val timezone: String,
    val hours: List<WeatherHour>,
    val sunTimes: List<WeatherSunTimes>
)

// Réponse JSON de l'API Open-Meteo
data class OpenMeteoWeatherResponse(
    val timezone: String?,
    val hourly: OpenMeteoWeatherHourly?,
    val daily: OpenMeteoWeatherDaily?,
    val error: Boolean? = false,
    val reason: String? = null
)

data class OpenMeteoWeatherHourly(
    val time: List<String>?,

    @SerializedName("temperature_2m")
    val temperatures: List<Double?>?,

    @SerializedName("wind_speed_10m")
    val windSpeeds: List<Double?>?,

    @SerializedName("wind_direction_10m")
    val windDirections: List<Double?>?,

    @SerializedName("wind_gusts_10m")
    val windGusts: List<Double?>?
)

data class OpenMeteoWeatherDaily(
    val time: List<String>?,
    val sunrise: List<String?>?,
    val sunset: List<String?>?
)

// Interface Retrofit
private interface OpenMeteoWeatherApi {

    @GET("v1/forecast")
    suspend fun getForecast(
        @Query("latitude") latitude: Double,
        @Query("longitude") longitude: Double,
        @Query("hourly") hourly: String = "temperature_2m,wind_speed_10m,wind_direction_10m,wind_gusts_10m",
        @Query("daily") daily: String = "sunrise,sunset",
        @Query("forecast_hours") forecastHours: Int,
        @Query("timezone") timezone: String = "auto",
        @Query("temperature_unit") temperatureUnit: String = "celsius",
        @Query("wind_speed_unit") windSpeedUnit: String = "kmh",
    ): OpenMeteoWeatherResponse
}

// Accès aux prévisions météo
object WeatherRepository {

    private val api: OpenMeteoWeatherApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://api.open-meteo.com/")
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(OpenMeteoWeatherApi::class.java)
    }

    suspend fun getForecast(
        latitude: Double,
        longitude: Double,
        forecastHours: Int
    ): WeatherForecast {

        val hoursRequested = forecastHours.coerceIn(24, 72)

        val response = api.getForecast(
            latitude = latitude,
            longitude = longitude,
            forecastHours = hoursRequested
        )

        if (response.error == true) {
            throw IOException(
                response.reason ?: "Erreur lors de la récupération météo"
            )
        }

        val hourly = response.hourly
            ?: throw IOException("Données horaires absentes")

        val times = hourly.time
            ?: throw IOException("Horaires météo absents")

        val temperatures = hourly.temperatures

        val hours = times.indices.map { index ->
            WeatherHour(
                time = times[index],
                temperatureC = temperatures?.getOrNull(index),
                windSpeedKmh = hourly.windSpeeds?.getOrNull(index),
                windDirectionDegrees = hourly.windDirections?.getOrNull(index),
                windGustsKmh = hourly.windGusts?.getOrNull(index)
            )
        }

        val sunTimes = response.daily?.let { daily ->
            daily.time?.mapIndexed { index, date ->
                WeatherSunTimes(
                    date = date,
                    sunrise = daily.sunrise?.getOrNull(index),
                    sunset = daily.sunset?.getOrNull(index)
                )
            }
        } ?: emptyList()

        return WeatherForecast(
            timezone = response.timezone ?: "GMT",
            hours = hours,
            sunTimes = sunTimes
        )
    }
}
