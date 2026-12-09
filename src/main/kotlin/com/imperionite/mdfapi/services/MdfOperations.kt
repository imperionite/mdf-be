package com.imperionite.mdfapi.services

import com.imperionite.mdfapi.models.PrescriptionRequest
import com.imperionite.mdfapi.models.PrescriptionResponse
import com.imperionite.mdfapi.models.PurchaseBatchRequest
import com.imperionite.mdfapi.models.PurchaseBatchResponse
import java.util.UUID

/** Contract used by HTTP routes; permits route tests without PostgreSQL. */
interface MdfOperations {
    fun listPrescriptions(user: UUID): List<PrescriptionResponse>

    fun getPrescription(user: UUID, id: UUID): PrescriptionResponse?

    fun createPrescription(user: UUID, request: PrescriptionRequest): PrescriptionResponse

    fun updatePrescription(user: UUID, id: UUID, request: PrescriptionRequest): PrescriptionResponse?

    fun deletePrescription(user: UUID, id: UUID): Boolean

    fun listPurchases(user: UUID, prescriptionId: UUID): List<PurchaseBatchResponse>

    fun createPurchase(user: UUID, prescriptionId: UUID, request: PurchaseBatchRequest): PurchaseBatchResponse

    fun deletePurchase(user: UUID, prescriptionId: UUID, batchId: UUID): Boolean
}
