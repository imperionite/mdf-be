package com.imperionite.mdfapi.routes

import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyncRoutesTest {
    private fun auth(builder: HttpRequestBuilder) {
        builder.headers.append(HttpHeaders.Authorization, "Bearer valid-test-token")
    }

    @Test
    fun `pull uses authenticated account and default pagination`() = testApplication {
        val sync = FakeSyncOperations()
        application { testApi(FakeMdfOperations(), sync) }

        val response = client.get("/api/v1/sync/pull") { auth(this) }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(testUserId, sync.lastUser)
        assertTrue(response.bodyAsText().contains("nextCursor"))
    }

    @Test
    fun `pull rejects page size above maximum`() = testApplication {
        application { testApi(FakeMdfOperations()) }
        val response = client.get("/api/v1/sync/pull?pageSize=501") { auth(this) }
        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    @Test
    fun `push accepts a batch and derives owner from authenticated principal`() = testApplication {
        val sync = FakeSyncOperations()
        application { testApi(FakeMdfOperations(), sync) }
        val operationId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        val aggregateId = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
        val response = client.post("/api/v1/sync/push") {
            auth(this)
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "operations": [{
                    "operationId": "$operationId",
                    "aggregateType": "PRESCRIPTION",
                    "aggregateId": "$aggregateId",
                    "operationType": "UPSERT",
                    "expectedRevision": 0,
                    "aggregate": {
                      "id": "$aggregateId",
                      "physicianName": "Test",
                      "prescriptionDate": "2026-12-13",
                      "notes": "",
                      "medicines": []
                    }
                  }]
                }
                """.trimIndent(),
            )
        }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(testUserId, sync.lastUser)
        assertEquals(1, sync.lastOperations.size)
        assertTrue(response.bodyAsText().contains("APPLIED"))
    }

    @Test
    fun `push rejects malformed operation enum as bad request`() = testApplication {
        application { testApi(FakeMdfOperations()) }
        val response = client.post("/api/v1/sync/push") {
            auth(this)
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "operations": [{
                    "operationId": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
                    "aggregateType": "UNKNOWN",
                    "aggregateId": "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
                    "operationType": "UPSERT"
                  }]
                }
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    @Test
    fun `pull rejects nonnumeric cursor and page size`() = testApplication {
        application { testApi(FakeMdfOperations()) }
        val badCursor = client.get("/api/v1/sync/pull?afterChangeId=abc") { auth(this) }
        val badPageSize = client.get("/api/v1/sync/pull?pageSize=abc") { auth(this) }
        assertEquals(HttpStatusCode.BadRequest, badCursor.status)
        assertEquals(HttpStatusCode.BadRequest, badPageSize.status)
    }

    @Test
    fun `sync endpoints require authentication`() = testApplication {
        application { testApi(FakeMdfOperations()) }
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/sync/pull").status)
        assertEquals(HttpStatusCode.Unauthorized, client.post("/api/v1/sync/push").status)
    }
}
