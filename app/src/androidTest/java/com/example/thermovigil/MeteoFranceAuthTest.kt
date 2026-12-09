package com.example.thermovigil

import kotlinx.coroutines.runBlocking
import org.junit.Assert
import org.junit.Test

class MeteoFranceAuthTest {

    @Test
    fun canObtainAccessToken() = runBlocking {
        val token = MeteoFranceAuth.getAccessToken()

        Assert.assertTrue(
            "Le jeton OAuth2 est vide",
            token.isNotBlank()
        )
    }
}