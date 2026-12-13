
package com.imperionite.mdfapi.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class ErrorResponse(val error: String, val message: String)

@Serializable
data class MeResponse(val id: String, val email: String?)

// ---------------------------------------------------------------------
// Existing prescription models
// ---------------------------------------------------------------------

@Serializable
data class MedicineRequest(
    val id: String,
    val medicineName: String,
    val prescribedQuantity: Double,
    val unit: String,
    val dosage: String = "",
    val dosageRegimen: String = "",
    val unitPriceCentavos: Long = 0,
    val sortOrder: Int = 0,
)

@Serializable
data class PrescriptionRequest(
    val id: String,
    val physicianName: String,
    val prescriptionDate: String,
    val notes: String = "",
    val medicines: List<MedicineRequest> = emptyList(),
)

@Serializable
data class MedicineResponse(
    val id: String,
    val medicineName: String,
    val prescribedQuantity: Double,
    val unit: String,
    val dosage: String,
    val dosageRegimen: String,
    val unitPriceCentavos: Long,
    val sortOrder: Int,
)

@Serializable
data class PrescriptionResponse(
    val id: String,
    val physicianName: String,
    val prescriptionDate: String,
    val notes: String,
    val revision: Long,
    val medicines: List<MedicineResponse>,
)

// ---------------------------------------------------------------------
// Existing purchase models
// ---------------------------------------------------------------------

@Serializable
data class PurchaseItemRequest(
    val id: String,
    val prescriptionMedicineId: String,
    val purchasedQuantity: Double,
    val unitPriceCentavos: Long,
    val sortOrder: Int = 0,
)

@Serializable
data class PurchaseBatchRequest(
    val id: String,
    val purchaseDate: String,
    val notes: String = "",
    val items: List<PurchaseItemRequest> = emptyList(),
)

@Serializable
data class PurchaseItemResponse(
    val id: String,
    val prescriptionMedicineId: String,
    val purchasedQuantity: Double,
    val unitPriceCentavos: Long,
    val sortOrder: Int,
)

@Serializable
data class PurchaseBatchResponse(
    val id: String,
    val prescriptionId: String,
    val purchaseDate: String,
    val notes: String,
    val revision: Long,
    val items: List<PurchaseItemResponse>,
)

// ---------------------------------------------------------------------
// Sync enums
// ---------------------------------------------------------------------

@Serializable
enum class SyncAggregateType {
    PRESCRIPTION,
    PURCHASE_BATCH,
}

@Serializable
enum class SyncOperationType {
    UPSERT,
    DELETE,
}

@Serializable
enum class SyncOperationStatus {
    APPLIED,
    CONFLICT,
    REJECTED,
}

@Serializable
enum class SyncChangeType {
    UPSERT,
    DELETE,
}

// ---------------------------------------------------------------------
// Typed aggregate payloads
// ---------------------------------------------------------------------

/**
 * Complete prescription snapshot submitted by the Android client.
 *
 * Child medicines are included in the same aggregate operation.
 */
@Serializable
data class MedicineSyncPayload(
    val id: String,
    val medicineName: String,
    val prescribedQuantity: Double,
    val unit: String,
    val dosage: String,
    val dosageRegimen: String,
    val unitPriceCentavos: Long,
    val sortOrder: Int,
)

@Serializable
data class PrescriptionSyncPayload(
    val id: String,
    val physicianName: String,
    val prescriptionDate: String,
    val notes: String,
    val medicines: List<MedicineSyncPayload>,
)

@Serializable
data class PurchaseItemSyncPayload(
    val id: String,
    val prescriptionMedicineId: String,
    val purchasedQuantity: Double,
    val unitPriceCentavos: Long,
    val sortOrder: Int,
)

/**
 * Complete purchase batch snapshot submitted by the Android client.
 *
 * prescriptionId identifies the parent prescription.
 * Child purchase items are included in the same aggregate operation.
 */
@Serializable
data class PurchaseBatchSyncPayload(
    val id: String,
    val prescriptionId: String,
    val purchaseDate: String,
    val notes: String,
    val items: List<PurchaseItemSyncPayload>,
)

// ---------------------------------------------------------------------
// Push request and response
// ---------------------------------------------------------------------

@Serializable
data class SyncPushRequest(val operations: List<SyncOperationRequest>)

@Serializable
data class SyncOperationRequest(
    val operationId: String,
    val aggregateType: SyncAggregateType,
    val aggregateId: String,
    val operationType: SyncOperationType,
    val expectedRevision: Long? = null,
    val aggregate: JsonElement? = null,
)

@Serializable
data class SyncPushResponse(val results: List<SyncOperationResult>)

@Serializable
data class SyncOperationResult(
    val operationId: String,
    val aggregateType: SyncAggregateType,
    val aggregateId: String,
    val status: SyncOperationStatus,
    val serverRevision: Long? = null,
    val replayed: Boolean = false,
    val errorCode: String? = null,
    val message: String? = null,
)

// ---------------------------------------------------------------------
// Pull request and response
// ---------------------------------------------------------------------

@Serializable
data class SyncChangeResponse(
    val changeId: Long,
    val aggregateType: SyncAggregateType,
    val aggregateId: String,
    val changeType: SyncChangeType,
    val aggregateRevision: Long,
    val payload: JsonElement? = null,
    val createdAt: String,
)

@Serializable
data class SyncPullResponse(val changes: List<SyncChangeResponse>, val nextCursor: Long, val hasMore: Boolean)

// ---------------------------------------------------------------------
// Sync limits and validation constants
// ---------------------------------------------------------------------

object SyncLimits {
    const val MAX_PUSH_OPERATIONS = 50
    const val DEFAULT_PULL_PAGE_SIZE = 100
    const val MAX_PULL_PAGE_SIZE = 500
}
