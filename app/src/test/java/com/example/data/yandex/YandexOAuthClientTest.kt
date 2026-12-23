package com.example.data.yandex

import com.example.data.SyncApiException
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class YandexOAuthClientTest {

    @Test
    fun exchangeCode_acceptsAlphanumericVerificationCode() = runBlocking {
        var captured: Request? = null
        val httpClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                captured = chain.request()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        """{"access_token":"access-token","refresh_token":"refresh-token","expires_in":3600}"""
                            .toResponseBody(),
                    )
                    .build()
            })
            .build()
        val client = YandexOAuthClient(RuntimeEnvironment.getApplication(), httpClient)

        val tokens = client.exchangeCode("a1B2c3D4e5F6g7H8", "test-code-verifier")

        assertEquals("access-token", tokens.accessToken)
        assertEquals("refresh-token", tokens.refreshToken)
        val request = captured
        assertNotNull(request)
        val body = request!!.body as FormBody
        val fields = (0 until body.size).associate { body.name(it) to body.value(it) }
        assertEquals("authorization_code", fields["grant_type"])
        assertEquals("a1B2c3D4e5F6g7H8", fields["code"])
        assertEquals("test-code-verifier", fields["code_verifier"])
    }

    @Test
    fun refreshToken_invalidGrantRequestsReauthentication() = runBlocking {
        val httpClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(400)
                    .message("Bad Request")
                    .body("""{"error":"invalid_grant","error_description":"Token has been revoked"}""".toResponseBody())
                    .build()
            })
            .build()
        val client = YandexOAuthClient(RuntimeEnvironment.getApplication(), httpClient)

        val error = try {
            client.refreshToken("revoked-refresh")
            throw AssertionError("Expected invalid_grant to fail")
        } catch (expected: SyncApiException) {
            expected
        }

        assertEquals(401, error.httpCode)
        assertEquals("invalid_grant", error.errorCode)
        assertTrue(error.message.contains("Войдите заново"))
    }

    @Test
    fun refreshToken_sendsPublicClientRequestAndParsesRotatedTokens() = runBlocking {
        var captured: Request? = null
        val httpClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                captured = chain.request()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        """{"access_token":"new-access","refresh_token":"new-refresh","expires_in":3600}"""
                            .toResponseBody(),
                    )
                    .build()
            })
            .build()
        val client = YandexOAuthClient(RuntimeEnvironment.getApplication(), httpClient)

        val tokens = client.refreshToken("old-refresh")

        assertEquals("new-access", tokens.accessToken)
        assertEquals("new-refresh", tokens.refreshToken)
        assertEquals(3600L, tokens.expiresInSeconds)
        val request = captured
        assertNotNull(request)
        assertEquals("https", request!!.url.scheme)
        assertEquals("oauth.yandex.ru", request.url.host)
        assertEquals("/token", request.url.encodedPath)
        val body = request.body as FormBody
        val fields = (0 until body.size).associate { body.name(it) to body.value(it) }
        assertEquals("refresh_token", fields["grant_type"])
        assertEquals("old-refresh", fields["refresh_token"])
        assertTrue(fields["client_id"].orEmpty().isNotBlank())
        assertFalse(fields.containsKey("client_secret"))
    }
}
