package com.imperionite.mdfapi.services
import com.imperionite.mdfapi.models.*
import com.imperionite.mdfapi.repositories.MdfRepository
import java.util.UUID

class MdfService(private val repository: MdfRepository) {
    fun listPrescriptions(user: UUID) = repository.listPrescriptions(user)
    fun getPrescription(user: UUID,id: UUID) = repository.getPrescription(user,id)
    fun createPrescription(user: UUID,request: PrescriptionRequest) = repository.createPrescription(user,request)
    fun updatePrescription(user: UUID,id: UUID,request: PrescriptionRequest) = repository.updatePrescription(user,id,request)
    fun deletePrescription(user: UUID,id: UUID) = repository.deletePrescription(user,id)
    fun listPurchases(user: UUID,prescriptionId: UUID) = repository.listPurchases(user,prescriptionId)
    fun createPurchase(user: UUID,prescriptionId: UUID,request: PurchaseBatchRequest) = repository.createPurchase(user,prescriptionId,request)
    fun deletePurchase(user: UUID,prescriptionId: UUID,batchId: UUID) = repository.deletePurchase(user,prescriptionId,batchId)
}
