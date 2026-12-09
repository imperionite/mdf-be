package com.imperionite.mdfapi.routes

import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.testing.testApplication
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PurchaseRoutesTest {
    private val prescriptionId = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc")
    private val batchId = UUID.fromString("eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee")
    private val itemId = UUID.fromString("ffffffff-ffff-4fff-8fff-ffffffffffff")
    private val medicineId = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd")

    private fun auth(builder: HttpRequestBuilder) {
        builder.headers.append(HttpHeaders.Authorization, "Bearer valid-test-token")
    }

    @Test fun `list purchases returns empty array`() = testApplication {
        application { testApi(FakeMdfOperations()) }
        val response = client.get("/api/v1/prescriptions/$prescriptionId/purchases") { auth(this) }
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("[]", response.bodyAsText())
    }

    @Test fun `create purchase returns created and binds path prescription`() = testApplication {
        val service = FakeMdfOperations()
        application { testApi(service) }
        val response =
            client.post("/api/v1/prescriptions/$prescriptionId/purchases") {
                auth(this)
                contentType(ContentType.Application.Json)
                setBody(
                    """{"id":"$batchId","purchaseDate":"2026-12-09","notes":"test","items":[{"id":"$itemId","prescriptionMedicineId":"$medicineId","purchasedQuantity":2.0,"unitPriceCentavos":1500}]}""",
                )
            }
        assertEquals(HttpStatusCode.Created, response.status)
        assertEquals(testUserId, service.lastUser)
        assertEquals(prescriptionId, service.lastPrescriptionId)
        assertTrue(response.bodyAsText().contains(batchId.toString()))
    }

    @Test fun `delete unknown purchase returns not found`() = testApplication {
        application { testApi(FakeMdfOperations()) }
        val response = client.delete("/api/v1/prescriptions/$prescriptionId/purchases/$batchId") { auth(this) }
        assertEquals(HttpStatusCode.NotFound, response.status)
    }

    @Test fun `purchase route rejects malformed prescription UUID`() = testApplication {
        application { testApi(FakeMdfOperations()) }
        val response = client.get("/api/v1/prescriptions/bad-id/purchases") { auth(this) }
        assertEquals(HttpStatusCode.BadRequest, response.status)
    }
}
