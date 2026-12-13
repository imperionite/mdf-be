package com.imperionite.mdfapi.routes

import com.imperionite.mdfapi.auth.AuthenticatedUser
import com.imperionite.mdfapi.models.*
import com.imperionite.mdfapi.plugins.configureStatusPages
import com.imperionite.mdfapi.services.MdfOperations
import com.imperionite.mdfapi.services.SyncOperations
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.routing.*
import kotlinx.serialization.json.Json
import java.util.UUID

internal val testUserId: UUID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
internal val otherUserId: UUID = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")

internal fun Application.testApi(service: MdfOperations, syncService: SyncOperations = FakeSyncOperations()) {
    configureStatusPages()
    install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    install(Authentication) {
        bearer("supabase") {
            authenticate { credential ->
                if (credential.token == "valid-test-token") AuthenticatedUser(testUserId, "test@example.com") else null
            }
        }
    }
    routing {
        authRoutes()
        prescriptionRoutes(service)
        purchaseRoutes(service)
        syncRoutes(syncService)
    }
}

internal class FakeMdfOperations : MdfOperations {
    val prescriptions = linkedMapOf<UUID, PrescriptionResponse>()
    val purchases = linkedMapOf<UUID, PurchaseBatchResponse>()
    var lastUser: UUID? = null
    var lastPrescriptionId: UUID? = null
    var lastBatchId: UUID? = null

    override fun listPrescriptions(user: UUID): List<PrescriptionResponse> {
        lastUser = user
        return prescriptions.values.toList()
    }

    override fun getPrescription(user: UUID, id: UUID): PrescriptionResponse? {
        lastUser = user
        return prescriptions[id]
    }

    override fun createPrescription(user: UUID, request: PrescriptionRequest): PrescriptionResponse {
        lastUser = user
        val response =
            PrescriptionResponse(
                request.id,
                request.physicianName,
                request.prescriptionDate,
                request.notes,
                1,
                request.medicines.map {
                    MedicineResponse(
                        it.id,
                        it.medicineName,
                        it.prescribedQuantity,
                        it.unit,
                        it.dosage,
                        it.dosageRegimen,
                        it.unitPriceCentavos,
                        it.sortOrder,
                    )
                },
            )
        prescriptions[UUID.fromString(request.id)] = response
        return response
    }

    override fun updatePrescription(user: UUID, id: UUID, request: PrescriptionRequest): PrescriptionResponse? {
        lastUser = user
        if (id !in prescriptions) return null
        val response =
            PrescriptionResponse(
                id.toString(),
                request.physicianName,
                request.prescriptionDate,
                request.notes,
                2,
                request.medicines.map {
                    MedicineResponse(
                        it.id,
                        it.medicineName,
                        it.prescribedQuantity,
                        it.unit,
                        it.dosage,
                        it.dosageRegimen,
                        it.unitPriceCentavos,
                        it.sortOrder,
                    )
                },
            )
        prescriptions[id] = response
        return response
    }

    override fun deletePrescription(user: UUID, id: UUID): Boolean {
        lastUser = user
        return prescriptions.remove(id) != null
    }

    override fun listPurchases(user: UUID, prescriptionId: UUID): List<PurchaseBatchResponse> {
        lastUser = user
        lastPrescriptionId = prescriptionId
        return purchases.values.filter { it.prescriptionId == prescriptionId.toString() }
    }

    override fun createPurchase(user: UUID, prescriptionId: UUID, request: PurchaseBatchRequest): PurchaseBatchResponse {
        lastUser = user
        lastPrescriptionId = prescriptionId
        val response =
            PurchaseBatchResponse(
                request.id,
                prescriptionId.toString(),
                request.purchaseDate,
                request.notes,
                1,
                request.items.map {
                    PurchaseItemResponse(
                        it.id,
                        it.prescriptionMedicineId,
                        it.purchasedQuantity,
                        it.unitPriceCentavos,
                        it.sortOrder,
                    )
                },
            )
        purchases[UUID.fromString(request.id)] = response
        return response
    }

    override fun deletePurchase(user: UUID, prescriptionId: UUID, batchId: UUID): Boolean {
        lastUser = user
        lastPrescriptionId = prescriptionId
        lastBatchId = batchId
        val batch = purchases[batchId] ?: return false
        if (batch.prescriptionId != prescriptionId.toString()) return false
        purchases.remove(batchId)
        return true
    }
}

internal class FakeSyncOperations : SyncOperations {
    var lastUser: UUID? = null
    var lastOperations: List<SyncOperationRequest> = emptyList()

    override fun push(owner: UUID, operations: List<SyncOperationRequest>): SyncPushResponse {
        lastUser = owner
        lastOperations = operations
        return SyncPushResponse(
            operations.map {
                SyncOperationResult(
                    operationId = it.operationId,
                    aggregateType = it.aggregateType,
                    aggregateId = it.aggregateId,
                    status = SyncOperationStatus.APPLIED,
                    serverRevision = 1,
                )
            },
        )
    }

    override fun pull(owner: UUID, afterChangeId: Long, pageSize: Int): SyncPullResponse {
        lastUser = owner
        return SyncPullResponse(emptyList(), afterChangeId, false)
    }
}
