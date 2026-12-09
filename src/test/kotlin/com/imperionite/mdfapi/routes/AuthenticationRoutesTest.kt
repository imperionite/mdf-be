package com.imperionite.mdfapi.routes

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AuthenticationRoutesTest {
    @Test fun `protected endpoint rejects missing bearer token`() = testApplication {
        application { testApi(FakeMdfOperations()) }
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/auth/me").status)
    }

    @Test fun `protected endpoint rejects invalid bearer token`() = testApplication {
        application { testApi(FakeMdfOperations()) }
        val response = client.get("/api/v1/auth/me") { headers.append(HttpHeaders.Authorization, "Bearer invalid") }
        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test fun `authenticated me endpoint returns principal identity`() = testApplication {
        application { testApi(FakeMdfOperations()) }
        val response = client.get("/api/v1/auth/me") { headers.append(HttpHeaders.Authorization, "Bearer valid-test-token") }
        assertEquals(HttpStatusCode.OK, response.status)
        assertTrue(response.bodyAsText().contains(testUserId.toString()))
        assertTrue(response.bodyAsText().contains("test@example.com"))
    }
}
