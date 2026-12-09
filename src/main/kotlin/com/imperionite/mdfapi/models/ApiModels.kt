package com.imperionite.mdfapi.models

import kotlinx.serialization.Serializable

@Serializable data class ErrorResponse(val error: String, val message: String)

@Serializable data class MeResponse(val id: String, val email: String?)

@Serializable data class MedicineRequest(
    val id: String,
    val medicineName: String,
    val prescribedQuantity: Double,
    val unit: String,
    val dosage: String = "",
    val dosageRegimen: String = "",
    val unitPriceCentavos: Long = 0,
    val sortOrder: Int = 0,
)

@Serializable data class PrescriptionRequest(
    val id: String,
    val physicianName: String,
    val prescriptionDate: String,
    val notes: String = "",
    val medicines: List<MedicineRequest> = emptyList(),
)

@Serializable data class MedicineResponse(
    val id: String,
    val medicineName: String,
    val prescribedQuantity: Double,
    val unit: String,
    val dosage: String,
    val dosageRegimen: String,
    val unitPriceCentavos: Long,
    val sortOrder: Int,
)

@Serializable data class PrescriptionResponse(
    val id: String,
    val physicianName: String,
    val prescriptionDate: String,
    val notes: String,
    val revision: Long,
    val medicines: List<MedicineResponse>,
)

@Serializable data class PurchaseItemRequest(
    val id: String,
    val prescriptionMedicineId: String,
    val purchasedQuantity: Double,
    val unitPriceCentavos: Long,
    val sortOrder: Int = 0,
)

@Serializable data class PurchaseBatchRequest(
    val id: String,
    val purchaseDate: String,
    val notes: String = "",
    val items: List<PurchaseItemRequest> = emptyList(),
)

@Serializable data class PurchaseItemResponse(
    val id: String,
    val prescriptionMedicineId: String,
    val purchasedQuantity: Double,
    val unitPriceCentavos: Long,
    val sortOrder: Int,
)

@Serializable data class PurchaseBatchResponse(
    val id: String,
    val prescriptionId: String,
    val purchaseDate: String,
    val notes: String,
    val revision: Long,
    val items: List<PurchaseItemResponse>,
)
