package com.bookledger.data.remote.homeserver

import com.bookledger.domain.model.HomeServerConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleRegistrationClientTest {

    @Test
    fun `loginWithGoogle parses unregistered pending and rejected 403 codes`() = runTest {
        val codes = listOf("unregistered", "registration_pending", "registration_rejected")
        for (expectedCode in codes) {
            val engine = MockEngine {
                respond(
                    content = """{"code":"$expectedCode","email":"mom@gmail.com","googleName":"엄마","detail":"안내 메시지"}""",
                    status = HttpStatusCode.Forbidden,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
            }
            val client = HomeServerClient(
                httpClient = HttpClient(engine),
                visionHttpClient = HttpClient(engine),
                configProvider = { HomeServerConfig() }
            )
            val result = client.loginWithGoogle("https://bookledger.example.ts.net", "id-token-sample-123456")
            assertTrue(result.isFailure)
            val err = result.exceptionOrNull() as HomeServerGoogleAuthException
            assertEquals(403, err.statusCode)
            assertEquals(expectedCode, err.code)
            assertEquals("mom@gmail.com", err.email)
            assertEquals("엄마", err.googleName)
            assertEquals("안내 메시지", err.message)
        }
    }

    @Test
    fun `submitGoogleRegistrationRequest posts payload and decodes 201 response`() = runTest {
        var capturedPath = ""
        var capturedBody = ""
        val engine = MockEngine { req ->
            capturedPath = req.url.encodedPath
            capturedBody = req.body.toByteArray().decodeToString()
            respond(
                content = """{"id":7,"email":"mom@gmail.com","displayName":"엄마","note":"안방 폰","status":"pending","message":"접수 완료"}""",
                status = HttpStatusCode.Created,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val client = HomeServerClient(
            httpClient = HttpClient(engine),
            visionHttpClient = HttpClient(engine),
            configProvider = { HomeServerConfig() }
        )
        val result = client.submitGoogleRegistrationRequest(
            baseUrl = "https://bookledger.example.ts.net/",
            idToken = "id-token-sample-123456",
            displayName = "엄마",
            note = "안방 폰"
        )
        assertTrue(result.isSuccess)
        assertEquals("/api/auth/google/register-request", capturedPath)
        val sentJson = Json.parseToJsonElement(capturedBody).jsonObject
        assertEquals("id-token-sample-123456", sentJson["idToken"]?.jsonPrimitive?.content)
        assertEquals("엄마", sentJson["displayName"]?.jsonPrimitive?.content)
        assertEquals("안방 폰", sentJson["note"]?.jsonPrimitive?.content)

        val dto = result.getOrThrow()
        assertEquals(7L, dto.id)
        assertEquals("pending", dto.status)
        assertEquals("접수 완료", dto.message)
    }
}
