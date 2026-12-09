package com.example.thermovigil

import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query

data class LocationResult(
    val name: String,
    val detail: String,
    val latitude: Double,
    val longitude: Double
)

// Open-Meteo

data class OpenMeteoResponse(
    val results: List<OpenMeteoLocation>?
)

data class OpenMeteoLocation(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val country: String?,
    val admin1: String?,
    val country_code: String?
)

interface OpenMeteoGeocodingApi {
    @GET("v1/search")
    suspend fun search(
        @Query("name") name: String,
        @Query("count") count: Int = 10,
        @Query("language") language: String = "fr"
    ): OpenMeteoResponse
}

// API Géo française

data class GeoFeatureCollection(
    val features: List<GeoFeature>?
)

data class GeoFeature(
    val properties: GeoProperties,
    val geometry: GeoGeometry?
)

data class GeoProperties(
    val nom: String,
    val code: String?,
    val codeDepartement: String?
)

data class GeoGeometry(
    val coordinates: List<Double>?
)

interface FrenchGeocodingApi {
    @GET("communes")
    suspend fun search(
        @Query("nom") name: String,
        @Query("fields") fields: String = "nom,code,codeDepartement,centre",
        @Query("format") format: String = "geojson",
        @Query("geometry") geometry: String = "centre"
    ): GeoFeatureCollection
}

object GeocodingRepository {

    private val openMeteo = Retrofit.Builder()
        .baseUrl("https://geocoding-api.open-meteo.com/")
        .addConverterFactory(GsonConverterFactory.create())
        .build()
        .create(OpenMeteoGeocodingApi::class.java)

    private val frenchApi = Retrofit.Builder()
        .baseUrl("https://geo.api.gouv.fr/")
        .addConverterFactory(GsonConverterFactory.create())
        .build()
        .create(FrenchGeocodingApi::class.java)

    suspend fun search(query: String): List<LocationResult> {

        val searchTerm = query.trim()
        if (searchTerm.length < 2) return emptyList()

        // Premier recours : Open-Meteo
        try {
            val response = openMeteo.search(searchTerm)

            val results = response.results.orEmpty().map {
                LocationResult(
                    name = it.name,
                    detail = listOfNotNull(it.admin1, it.country)
                        .distinct()
                        .joinToString(", "),
                    latitude = it.latitude,
                    longitude = it.longitude
                )
            }

            if (results.isNotEmpty()) return results

        } catch (_: Exception) {
            // Le service est indisponible : essayer le secours.
        }

        // Secours : communes françaises
        return try {
            frenchApi.search(searchTerm).features.orEmpty()
                .mapNotNull { feature ->
                    val coordinates = feature.geometry?.coordinates
                    if (coordinates == null || coordinates.size < 2) {
                        null
                    } else {
                        LocationResult(
                            name = feature.properties.nom,
                            detail = "France - département " +
                                    (feature.properties.codeDepartement ?: ""),
                            longitude = coordinates[0],
                            latitude = coordinates[1]
                        )
                    }
                }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
