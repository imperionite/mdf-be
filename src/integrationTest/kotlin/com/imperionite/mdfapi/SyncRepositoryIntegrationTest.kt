package com.imperionite.mdfapi

import com.imperionite.mdfapi.database.AccountTransaction
import com.imperionite.mdfapi.models.MedicineRequest
import com.imperionite.mdfapi.models.MedicineSyncPayload
import com.imperionite.mdfapi.models.PrescriptionRequest
import com.imperionite.mdfapi.models.PrescriptionSyncPayload
import com.imperionite.mdfapi.models.PurchaseBatchRequest
import com.imperionite.mdfapi.models.PurchaseBatchSyncPayload
import com.imperionite.mdfapi.models.PurchaseItemRequest
import com.imperionite.mdfapi.models.PurchaseItemSyncPayload
import com.imperionite.mdfapi.models.SyncAggregateType
import com.imperionite.mdfapi.models.SyncOperationRequest
import com.imperionite.mdfapi.models.SyncOperationStatus
import com.imperionite.mdfapi.models.SyncOperationType
import com.imperionite.mdfapi.repositories.MdfRepository
import com.imperionite.mdfapi.repositories.SyncRepository
import com.imperionite.mdfapi.services.SyncService
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SyncRepositoryIntegrationTest {
    private val transaction by lazy { AccountTransaction(DatabaseTestSupport.appDataSource) }
    private val mdf by lazy { MdfRepository(transaction) }
    private val sync by lazy { SyncRepository(transaction) }
    private val syncService by lazy { SyncService(sync) }

    private fun prescriptionRequest(prescriptionId: UUID, medicineId: UUID) = PrescriptionRequest(
        id = prescriptionId.toString(),
        physicianName = "Sync Integration Physician",
        prescriptionDate = "2026-12-13",
        notes = "Sync integration test",
        medicines = listOf(
            MedicineRequest(
                id = medicineId.toString(),
                medicineName = "Sync Integration Medicine",
                prescribedQuantity = 12.0,
                unit = "tablet",
                dosage = "1 tablet",
                dosageRegimen = "Once daily",
                unitPriceCentavos = 2500,
                sortOrder = 0,
            ),
        ),
    )

    private fun prescriptionOperation(
        operationId: UUID,
        prescriptionId: UUID,
        expectedRevision: Long,
        physicianName: String = "Sync Integration Physician",
        medicines: List<MedicineSyncPayload> = emptyList(),
    ) = SyncOperationRequest(
        operationId = operationId.toString(),
        aggregateType = SyncAggregateType.PRESCRIPTION,
        aggregateId = prescriptionId.toString(),
        operationType = SyncOperationType.UPSERT,
        expectedRevision = expectedRevision,
        aggregate = Json.parseToJsonElement(
            Json.encodeToString(
                PrescriptionSyncPayload(
                    id = prescriptionId.toString(),
                    physicianName = physicianName,
                    prescriptionDate = "2026-12-13",
                    notes = "Sync integration test",
                    medicines = medicines,
                ),
            ),
        ),
    )

    @Test
    fun `push create is idempotent and records one complete snapshot`() {
        DatabaseTestSupport.verifyConfiguration()
        val owner = DatabaseTestSupport.userA
        val before = DatabaseTestSupport.currentCursor(owner)
        val prescriptionId = UUID.randomUUID()
        val medicineId = UUID.randomUUID()
        val operation = prescriptionOperation(
            UUID.randomUUID(),
            prescriptionId,
            0,
            medicines = listOf(
                MedicineSyncPayload(
                    id = medicineId.toString(),
                    medicineName = "Pushed Medicine",
                    prescribedQuantity = 5.0,
                    unit = "tablet",
                    dosage = "1 tablet",
                    dosageRegimen = "Once daily",
                    unitPriceCentavos = 1250,
                    sortOrder = 0,
                ),
            ),
        )

        try {
            val first = syncService.push(owner, listOf(operation)).results.single()
            val replay = syncService.push(owner, listOf(operation)).results.single()

            assertEquals(SyncOperationStatus.APPLIED, first.status)
            assertFalse(first.replayed)
            assertEquals(SyncOperationStatus.APPLIED, replay.status)
            assertTrue(replay.replayed)
            assertEquals(1L, replay.serverRevision)
            assertEquals("Pushed Medicine", mdf.getPrescription(owner, prescriptionId)?.medicines?.single()?.medicineName)

            val changes = sync.pull(owner, before, 100).changes
            assertEquals(1, changes.size)
            assertEquals("UPSERT", changes.single().changeType.name)
            assertNotNull(changes.single().payload)
            val prescriptionSnapshot = changes.single().payload as kotlinx.serialization.json.JsonObject
            assertEquals(1, (prescriptionSnapshot["medicines"] as kotlinx.serialization.json.JsonArray).size)
            assertEquals(1L, changes.single().aggregateRevision)
        } finally {
            DatabaseTestSupport.deletePrescription(prescriptionId)
        }
    }

    @Test
    fun `reusing operation ID with different payload is rejected`() {
        DatabaseTestSupport.verifyConfiguration()
        val owner = DatabaseTestSupport.userA
        val prescriptionId = UUID.randomUUID()
        val operationId = UUID.randomUUID()

        try {
            val first = syncService.push(owner, listOf(prescriptionOperation(operationId, prescriptionId, 0))).results.single()
            val changed = syncService.push(
                owner,
                listOf(prescriptionOperation(operationId, prescriptionId, 0, "Changed Physician")),
            ).results.single()

            assertEquals(SyncOperationStatus.APPLIED, first.status)
            assertEquals(SyncOperationStatus.REJECTED, changed.status)
            assertEquals("OPERATION_ID_REUSED", changed.errorCode)
        } finally {
            DatabaseTestSupport.deletePrescription(prescriptionId)
        }
    }

    @Test
    fun `stale expected revision returns conflict without changing aggregate`() {
        DatabaseTestSupport.verifyConfiguration()
        val owner = DatabaseTestSupport.userA
        val prescriptionId = UUID.randomUUID()
        val medicineId = UUID.randomUUID()

        try {
            mdf.createPrescription(owner, prescriptionRequest(prescriptionId, medicineId))
            val result = syncService.push(owner, listOf(prescriptionOperation(UUID.randomUUID(), prescriptionId, 0))).results.single()

            assertEquals(SyncOperationStatus.CONFLICT, result.status)
            assertEquals(1L, result.serverRevision)
            assertEquals("Sync Integration Physician", mdf.getPrescription(owner, prescriptionId)?.physicianName)
        } finally {
            DatabaseTestSupport.deletePrescription(prescriptionId)
        }
    }

    @Test
    fun `CRUD mutations produce one change each and pull paginates`() {
        DatabaseTestSupport.verifyConfiguration()
        val owner = DatabaseTestSupport.userA
        val before = DatabaseTestSupport.currentCursor(owner)
        val firstId = UUID.randomUUID()
        val secondId = UUID.randomUUID()

        try {
            mdf.createPrescription(owner, prescriptionRequest(firstId, UUID.randomUUID()))
            mdf.createPrescription(owner, prescriptionRequest(secondId, UUID.randomUUID()))

            val firstPage = sync.pull(owner, before, 1)
            assertEquals(1, firstPage.changes.size)
            assertTrue(firstPage.hasMore)
            val secondPage = sync.pull(owner, firstPage.nextCursor, 1)
            assertEquals(1, secondPage.changes.size)
            assertFalse(secondPage.hasMore)
            assertTrue(secondPage.nextCursor > firstPage.nextCursor)
        } finally {
            DatabaseTestSupport.deletePrescription(firstId)
            DatabaseTestSupport.deletePrescription(secondId)
        }
    }

    @Test
    fun `concurrent creates for the same aggregate produce one apply and one conflict`() {
        DatabaseTestSupport.verifyConfiguration()
        val owner = DatabaseTestSupport.userA
        val prescriptionId = UUID.randomUUID()
        val executor = Executors.newFixedThreadPool(2)

        try {
            val operations = listOf(
                prescriptionOperation(UUID.randomUUID(), prescriptionId, 0, "Concurrent Creator A"),
                prescriptionOperation(UUID.randomUUID(), prescriptionId, 0, "Concurrent Creator B"),
            )
            val tasks = operations.map { operation ->
                Callable { syncService.push(owner, listOf(operation)).results.single() }
            }
            val results = executor.invokeAll(tasks).map { it.get() }

            assertEquals(1, results.count { it.status == SyncOperationStatus.APPLIED })
            assertEquals(1, results.count { it.status == SyncOperationStatus.CONFLICT })
            assertNotNull(mdf.getPrescription(owner, prescriptionId))
        } finally {
            executor.shutdownNow()
            DatabaseTestSupport.deletePrescription(prescriptionId)
        }
    }

    @Test
    fun `concurrent CRUD mutations allocate unique monotonic account cursors`() {
        DatabaseTestSupport.verifyConfiguration()
        val owner = DatabaseTestSupport.userA
        val before = DatabaseTestSupport.currentCursor(owner)
        val prescriptionIds = List(8) { UUID.randomUUID() }
        val executor = Executors.newFixedThreadPool(4)

        try {
            val tasks = prescriptionIds.map { prescriptionId ->
                Callable {
                    mdf.createPrescription(owner, prescriptionRequest(prescriptionId, UUID.randomUUID()))
                }
            }
            executor.invokeAll(tasks).forEach { it.get() }

            val changes = sync.pull(owner, before, 100).changes
                .filter { it.aggregateId in prescriptionIds.map(UUID::toString) }
            val changeIds = changes.map { it.changeId }

            assertEquals(prescriptionIds.size, changes.size)
            assertEquals(prescriptionIds.size, changeIds.distinct().size)
            assertEquals(changeIds.sorted(), changeIds)
            assertEquals((before + 1..before + prescriptionIds.size).toList(), changeIds)
        } finally {
            executor.shutdownNow()
            prescriptionIds.forEach(DatabaseTestSupport::deletePrescription)
        }
    }

    @Test
    fun `prescription deletion records dependent purchase deletion and parent deletion`() {
        DatabaseTestSupport.verifyConfiguration()
        val owner = DatabaseTestSupport.userA
        val before = DatabaseTestSupport.currentCursor(owner)
        val prescriptionId = UUID.randomUUID()
        val medicineId = UUID.randomUUID()
        val batchId = UUID.randomUUID()

        try {
            mdf.createPrescription(owner, prescriptionRequest(prescriptionId, medicineId))
            mdf.createPurchase(
                owner,
                prescriptionId,
                PurchaseBatchRequest(
                    id = batchId.toString(),
                    purchaseDate = "2026-12-13",
                    notes = "Historical purchase",
                    items = listOf(
                        PurchaseItemRequest(UUID.randomUUID().toString(), medicineId.toString(), 2.0, 2500),
                    ),
                ),
            )
            val purchaseChanges = sync.pull(owner, before, 100).changes
            assertEquals(1, purchaseChanges.count { it.aggregateId == batchId.toString() })
            val purchaseChange = purchaseChanges.single { it.aggregateId == batchId.toString() }
            assertEquals(SyncAggregateType.PURCHASE_BATCH, purchaseChange.aggregateType)
            assertEquals("UPSERT", purchaseChange.changeType.name)
            assertNotNull(purchaseChange.payload)

            val deletionCursor = DatabaseTestSupport.currentCursor(owner)
            assertTrue(mdf.deletePrescription(owner, prescriptionId))

            val changes = sync.pull(owner, deletionCursor, 100).changes
            assertEquals(2, changes.size)
            assertEquals(listOf(SyncAggregateType.PURCHASE_BATCH, SyncAggregateType.PRESCRIPTION), changes.map { it.aggregateType })
            assertTrue(changes.all { it.changeType.name == "DELETE" && it.payload == null })
        } finally {
            DatabaseTestSupport.deletePrescription(prescriptionId)
        }
    }

    @Test
    fun `purchase batch push upserts complete snapshot and supports optimistic delete`() {
        DatabaseTestSupport.verifyConfiguration()
        val owner = DatabaseTestSupport.userA
        val prescriptionId = UUID.randomUUID()
        val medicineId = UUID.randomUUID()
        val batchId = UUID.randomUUID()
        val itemId = UUID.randomUUID()

        try {
            mdf.createPrescription(owner, prescriptionRequest(prescriptionId, medicineId))
            val before = DatabaseTestSupport.currentCursor(owner)
            fun operation(operationId: UUID, expectedRevision: Long, notes: String) = SyncOperationRequest(
                operationId = operationId.toString(),
                aggregateType = SyncAggregateType.PURCHASE_BATCH,
                aggregateId = batchId.toString(),
                operationType = SyncOperationType.UPSERT,
                expectedRevision = expectedRevision,
                aggregate = Json.parseToJsonElement(
                    Json.encodeToString(
                        PurchaseBatchSyncPayload(
                            id = batchId.toString(),
                            prescriptionId = prescriptionId.toString(),
                            purchaseDate = "2026-12-13",
                            notes = notes,
                            items = listOf(PurchaseItemSyncPayload(itemId.toString(), medicineId.toString(), 3.0, 2600, 0)),
                        ),
                    ),
                ),
            )

            val created = syncService.push(owner, listOf(operation(UUID.randomUUID(), 0, "Initial purchase"))).results.single()
            assertEquals(SyncOperationStatus.APPLIED, created.status)
            assertEquals(1L, created.serverRevision)
            val firstChange = sync.pull(owner, before, 20).changes.single { it.aggregateId == batchId.toString() }
            assertNotNull(firstChange.payload)
            val purchaseSnapshot = firstChange.payload as kotlinx.serialization.json.JsonObject
            assertEquals(1, (purchaseSnapshot["items"] as kotlinx.serialization.json.JsonArray).size)

            val updated = syncService.push(owner, listOf(operation(UUID.randomUUID(), 1, "Updated purchase"))).results.single()
            assertEquals(SyncOperationStatus.APPLIED, updated.status)
            assertEquals(2L, updated.serverRevision)

            val deleted = syncService.push(
                owner,
                listOf(
                    SyncOperationRequest(
                        operationId = UUID.randomUUID().toString(),
                        aggregateType = SyncAggregateType.PURCHASE_BATCH,
                        aggregateId = batchId.toString(),
                        operationType = SyncOperationType.DELETE,
                        expectedRevision = 2,
                    ),
                ),
            ).results.single()
            assertEquals(SyncOperationStatus.APPLIED, deleted.status)
            assertEquals(3L, deleted.serverRevision)

            val resurrection = syncService.push(
                owner,
                listOf(operation(UUID.randomUUID(), 2, "Attempted resurrection")),
            ).results.single()
            assertEquals(SyncOperationStatus.CONFLICT, resurrection.status)
            assertEquals(3L, resurrection.serverRevision)

            val deleteChange = sync.pull(owner, DatabaseTestSupport.currentCursor(owner) - 1, 10).changes.single()
            assertEquals("DELETE", deleteChange.changeType.name)
            assertEquals(null, deleteChange.payload)
        } finally {
            DatabaseTestSupport.deletePrescription(prescriptionId)
        }
    }

    @Test
    fun `prescription update emits one complete snapshot with incremented revision`() {
        DatabaseTestSupport.verifyConfiguration()
        val owner = DatabaseTestSupport.userA
        val prescriptionId = UUID.randomUUID()
        val medicineId = UUID.randomUUID()

        try {
            mdf.createPrescription(owner, prescriptionRequest(prescriptionId, medicineId))
            val beforeUpdate = DatabaseTestSupport.currentCursor(owner)
            val updated = mdf.updatePrescription(
                owner,
                prescriptionId,
                prescriptionRequest(prescriptionId, medicineId).copy(
                    physicianName = "Updated Sync Physician",
                    notes = "Updated snapshot",
                ),
            )

            assertNotNull(updated)
            val changes = sync.pull(owner, beforeUpdate, 10).changes
            assertEquals(1, changes.size)
            assertEquals(2L, changes.single().aggregateRevision)
            assertEquals(
                "Updated Sync Physician",
                changes.single().payload?.let {
                    (it as kotlinx.serialization.json.JsonObject)["physicianName"]?.toString()?.trim('"')
                },
            )
        } finally {
            DatabaseTestSupport.deletePrescription(prescriptionId)
        }
    }

    @Test
    fun `mixed push batch applies valid operation and conflicts stale operation independently`() {
        DatabaseTestSupport.verifyConfiguration()
        val owner = DatabaseTestSupport.userA
        val existingId = UUID.randomUUID()
        val newId = UUID.randomUUID()

        try {
            mdf.createPrescription(owner, prescriptionRequest(existingId, UUID.randomUUID()))
            val results = syncService.push(
                owner,
                listOf(
                    prescriptionOperation(UUID.randomUUID(), newId, 0),
                    prescriptionOperation(UUID.randomUUID(), existingId, 0, "Stale Physician"),
                ),
            ).results

            assertEquals(2, results.size)
            assertEquals(SyncOperationStatus.APPLIED, results[0].status)
            assertEquals(SyncOperationStatus.CONFLICT, results[1].status)
            assertEquals("Sync Integration Physician", mdf.getPrescription(owner, existingId)?.physicianName)
            assertNotNull(mdf.getPrescription(owner, newId))
        } finally {
            DatabaseTestSupport.deletePrescription(existingId)
            DatabaseTestSupport.deletePrescription(newId)
        }
    }

    @Test
    fun `database constraint failure rolls back only the rejected operation`() {
        DatabaseTestSupport.verifyConfiguration()
        val owner = DatabaseTestSupport.userA
        val before = DatabaseTestSupport.currentCursor(owner)
        val prescriptionId = UUID.randomUUID()
        val invalidOperation = prescriptionOperation(
            UUID.randomUUID(),
            prescriptionId,
            0,
            medicines = listOf(
                MedicineSyncPayload(
                    id = UUID.randomUUID().toString(),
                    medicineName = "Invalid Quantity Medicine",
                    prescribedQuantity = -1.0,
                    unit = "tablet",
                    dosage = "1 tablet",
                    dosageRegimen = "Once daily",
                    unitPriceCentavos = 100,
                    sortOrder = 0,
                ),
            ),
        )

        try {
            val result = syncService.push(owner, listOf(invalidOperation)).results.single()
            assertEquals(SyncOperationStatus.REJECTED, result.status)
            assertEquals("DATA_INTEGRITY_VIOLATION", result.errorCode)
            assertEquals(null, mdf.getPrescription(owner, prescriptionId))
            assertTrue(sync.pull(owner, before, 100).changes.none { it.aggregateId == prescriptionId.toString() })
        } finally {
            DatabaseTestSupport.deletePrescription(prescriptionId)
        }
    }

    @Test
    fun `pull never exposes another account changes`() {
        DatabaseTestSupport.verifyConfiguration()
        val prescriptionId = UUID.randomUUID()

        try {
            syncService.push(DatabaseTestSupport.userA, listOf(prescriptionOperation(UUID.randomUUID(), prescriptionId, 0)))
            val otherAccountChanges = sync.pull(DatabaseTestSupport.userB, 0, 500).changes
            assertTrue(otherAccountChanges.none { it.aggregateId == prescriptionId.toString() })
        } finally {
            DatabaseTestSupport.deletePrescription(prescriptionId)
        }
    }

    @Test
    fun `invalid aggregate payload is rejected without partial mutation`() {
        DatabaseTestSupport.verifyConfiguration()
        val owner = DatabaseTestSupport.userA
        val before = DatabaseTestSupport.currentCursor(owner)
        val prescriptionId = UUID.randomUUID()
        val invalid = prescriptionOperation(UUID.randomUUID(), prescriptionId, 0).copy(
            aggregate = Json.parseToJsonElement(
                """{"id":"$prescriptionId","physicianName":"Invalid Date","prescriptionDate":"not-a-date","notes":"","medicines":[]}""",
            ),
        )

        try {
            val result = syncService.push(owner, listOf(invalid)).results.single()
            assertEquals(SyncOperationStatus.REJECTED, result.status)
            assertEquals(null, mdf.getPrescription(owner, prescriptionId))
            assertTrue(sync.pull(owner, before, 100).changes.none { it.aggregateId == prescriptionId.toString() })
        } finally {
            DatabaseTestSupport.deletePrescription(prescriptionId)
        }
    }
}
