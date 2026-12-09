package com.imperionite.mdfapi.services
import com.imperionite.mdfapi.models.*
import com.imperionite.mdfapi.repositories.MdfRepository
import java.util.UUID

class MdfService(private val repository: MdfRepository) : MdfOperations {
    override fun listPrescriptions(user: UUID) = repository.listPrescriptions(user)

    override fun getPrescription(user: UUID, id: UUID) = repository.getPrescription(user, id)

    override fun createPrescription(user: UUID, request: PrescriptionRequest) = repository.createPrescription(user, request)

    override fun updatePrescription(user: UUID, id: UUID, request: PrescriptionRequest) = repository.updatePrescription(user, id, request)

    override fun deletePrescription(user: UUID, id: UUID) = repository.deletePrescription(user, id)

    override fun listPurchases(user: UUID, prescriptionId: UUID) = repository.listPurchases(user, prescriptionId)

    override fun createPurchase(user: UUID, prescriptionId: UUID, request: PurchaseBatchRequest) =
        repository.createPurchase(user, prescriptionId, request)

    override fun deletePurchase(user: UUID, prescriptionId: UUID, batchId: UUID) = repository.deletePurchase(user, prescriptionId, batchId)
}
