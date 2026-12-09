
package com.example.thermovigil

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.Header
import retrofit2.http.POST
import java.io.IOException

private data class MeteoFranceTokenResponse(
    val access_token: String,
    val expires_in: Long,
    val token_type: String?
)

private interface MeteoFranceAuthApi {

    @FormUrlEncoded
    @POST("token")
    suspend fun getToken(
        @Field("grant_type") grantType: String,
        @Header("Authorization") authorization: String
    ): MeteoFranceTokenResponse
}

object MeteoFranceAuth {

    private val api: MeteoFranceAuthApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://portail-api.meteofrance.fr/")
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(MeteoFranceAuthApi::class.java)
    }

    private val mutex = Mutex()

    private var cachedToken: String? = null
    private var expirationTimeMillis: Long = 0L

    suspend fun getAccessToken(): String = mutex.withLock {

        val now = System.currentTimeMillis()

        val existingToken = cachedToken

        if (
            existingToken != null &&
            now < expirationTimeMillis - 60_000L
        ) {
            return@withLock existingToken
        }

        val basicAuth = BuildConfig.METEO_FRANCE_BASIC_AUTH

        if (basicAuth.isBlank()) {
            throw IOException(
                "Identifiant Basic Météo-France absent de local.properties"
            )
        }

        val response = try {
            api.getToken(
                grantType = "client_credentials",
                authorization = "Basic $basicAuth"
            )
        } catch (e: HttpException) {
            val errorBody = e.response()?.errorBody()?.string()
            throw IOException(
                "Erreur OAuth2 HTTP ${e.code()} : ${errorBody ?: "aucun détail"}",
                e
            )
        }

        cachedToken = response.access_token
        expirationTimeMillis =
            System.currentTimeMillis() + response.expires_in * 1000L

        response.access_token
    }
}
