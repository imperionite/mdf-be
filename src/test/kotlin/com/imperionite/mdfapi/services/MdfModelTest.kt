package com.imperionite.mdfapi.services

import com.imperionite.mdfapi.models.PrescriptionRequest
import com.imperionite.mdfapi.models.PurchaseBatchRequest
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MdfModelTest {
    @Test fun `valid UUID strings parse consistently`() {
        val id = UUID.randomUUID().toString()
        assertEquals(id, UUID.fromString(id).toString())
    }

    @Test fun `malformed UUID is rejected by UUID parser`() {
        assertFailsWith<IllegalArgumentException> { UUID.fromString("not-a-uuid") }
    }

    @Test fun `prescription request defaults optional notes and medicines`() {
        val request = PrescriptionRequest(UUID.randomUUID().toString(), "Dr Test", "2026-12-09")
        assertEquals("", request.notes)
        assertEquals(emptyList(), request.medicines)
    }

    @Test fun `purchase request defaults optional notes and items`() {
        val request = PurchaseBatchRequest(UUID.randomUUID().toString(), "2026-12-09")
        assertEquals("", request.notes)
        assertEquals(emptyList(), request.items)
    }
}
