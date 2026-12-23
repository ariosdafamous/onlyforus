package com.example.data.yandex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class YandexPkceTest {
    @Test
    fun createVerifier_returnsBase64UrlSafeRandomValue() {
        val verifier = YandexPkce.createVerifier()

        assertEquals(43, verifier.length)
        assertTrue(verifier.matches(Regex("[A-Za-z0-9_-]{43}")))
    }

    @Test
    fun createChallenge_matchesRfc7636S256Example() {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"

        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            YandexPkce.createChallenge(verifier),
        )
    }
}
