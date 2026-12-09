package com.imperionite.mdfapi.routes

import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.testing.testApplication
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PrescriptionRoutesTest {
    private val prescriptionId = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc")
    private val medicineId = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd")

    private fun auth(builder: HttpRequestBuilder) {
        builder.headers.append(HttpHeaders.Authorization, "Bearer valid-test-token")
    }

    @Test fun `list prescriptions returns empty array and uses authenticated account`() = testApplication {
        val service = FakeMdfOperations()
        application { testApi(service) }
        val response = client.get("/api/v1/prescriptions") { auth(this) }
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("[]", response.bodyAsText())
        assertEquals(testUserId, service.lastUser)
    }

    @Test fun `create prescription returns created and records account identity`() = testApplication {
        val service = FakeMdfOperations()
        application { testApi(service) }
        val response =
            client.post("/api/v1/prescriptions") {
                auth(this)
                contentType(ContentType.Application.Json)
                setBody(
                    """{"id":"$prescriptionId","physicianName":"Dr Test","prescriptionDate":"2026-12-09","notes":"note","medicines":[{"id":"$medicineId","medicineName":"Medicine A","prescribedQuantity":10.0,"unit":"tablet"}]}""",
                )
            }
        assertEquals(HttpStatusCode.Created, response.status)
        assertEquals(testUserId, service.lastUser)
        assertTrue(response.bodyAsText().contains(prescriptionId.toString()))
    }

    @Test fun `get unknown prescription returns not found`() = testApplication {
        application { testApi(FakeMdfOperations()) }
        val response = client.get("/api/v1/prescriptions/$prescriptionId") { auth(this) }
        assertEquals(HttpStatusCode.NotFound, response.status)
    }

    @Test fun `malformed prescription UUID maps to bad request`() = testApplication {
        application { testApi(FakeMdfOperations()) }
        val response = client.get("/api/v1/prescriptions/not-a-uuid") { auth(this) }
        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    @Test fun `delete unknown prescription returns not found`() = testApplication {
        application { testApi(FakeMdfOperations()) }
        val response = client.delete("/api/v1/prescriptions/$prescriptionId") { auth(this) }
        assertEquals(HttpStatusCode.NotFound, response.status)
    }
}
