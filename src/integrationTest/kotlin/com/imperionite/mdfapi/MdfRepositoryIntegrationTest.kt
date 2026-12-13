package com.imperionite.mdfapi

import com.imperionite.mdfapi.database.AccountTransaction
import com.imperionite.mdfapi.models.MedicineRequest
import com.imperionite.mdfapi.models.PrescriptionRequest
import com.imperionite.mdfapi.models.PurchaseBatchRequest
import com.imperionite.mdfapi.models.PurchaseItemRequest
import com.imperionite.mdfapi.repositories.MdfRepository
import java.sql.SQLException
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MdfRepositoryIntegrationTest {
    private val repository by lazy {
        MdfRepository(AccountTransaction(DatabaseTestSupport.appDataSource))
    }

    private fun newPrescriptionRequest(prescriptionId: UUID, medicineId: UUID, quantity: Double = 10.0) = PrescriptionRequest(
        id = prescriptionId.toString(),
        physicianName = "Integration Test Physician",
        prescriptionDate = "2026-12-12",
        notes = "Created by MDF integration test",
        medicines = listOf(
            MedicineRequest(
                id = medicineId.toString(),
                medicineName = "Integration Test Medicine",
                prescribedQuantity = quantity,
                unit = "tablet",
                dosage = "1 tablet",
                dosageRegimen = "Once daily",
                unitPriceCentavos = 1250,
                sortOrder = 0,
            ),
        ),
    )

    @Test
    fun `prescription and medicine persist and can be read by their owner`() {
        DatabaseTestSupport.verifyConfiguration()

        val prescriptionId = UUID.randomUUID()
        val medicineId = UUID.randomUUID()

        try {
            val created = repository.createPrescription(
                DatabaseTestSupport.userA,
                newPrescriptionRequest(prescriptionId, medicineId),
            )

            assertEquals(prescriptionId.toString(), created.id)
            assertEquals(1, created.medicines.size)
            assertEquals(medicineId.toString(), created.medicines.single().id)

            val retrieved = repository.getPrescription(
                DatabaseTestSupport.userA,
                prescriptionId,
            )

            assertNotNull(retrieved)
            assertEquals(created.id, retrieved.id)
            assertEquals("Integration Test Physician", retrieved.physicianName)
            assertEquals("Integration Test Medicine", retrieved.medicines.single().medicineName)
        } finally {
            DatabaseTestSupport.deletePrescription(prescriptionId)
        }
    }

    @Test
    fun `one account cannot read another account prescription`() {
        DatabaseTestSupport.verifyConfiguration()

        val prescriptionId = UUID.randomUUID()
        val medicineId = UUID.randomUUID()

        try {
            repository.createPrescription(
                DatabaseTestSupport.userA,
                newPrescriptionRequest(prescriptionId, medicineId),
            )

            val ownerCanRead = repository.getPrescription(
                DatabaseTestSupport.userA,
                prescriptionId,
            )

            val otherAccountCannotRead = repository.getPrescription(
                DatabaseTestSupport.userB,
                prescriptionId,
            )

            val otherAccountList = repository.listPrescriptions(
                DatabaseTestSupport.userB,
            )

            assertNotNull(ownerCanRead)
            assertNull(otherAccountCannotRead)
            assertTrue(otherAccountList.none { it.id == prescriptionId.toString() })
        } finally {
            DatabaseTestSupport.deletePrescription(prescriptionId)
        }
    }

    @Test
    fun `failed medicine insert rolls back the prescription transaction`() {
        DatabaseTestSupport.verifyConfiguration()

        val prescriptionId = UUID.randomUUID()
        val medicineId = UUID.randomUUID()

        try {
            assertFailsWith<SQLException> {
                repository.createPrescription(
                    DatabaseTestSupport.userA,
                    newPrescriptionRequest(
                        prescriptionId = prescriptionId,
                        medicineId = medicineId,
                        quantity = -1.0,
                    ),
                )
            }

            val result = repository.getPrescription(
                DatabaseTestSupport.userA,
                prescriptionId,
            )

            assertNull(result, "The prescription insert should have rolled back.")
        } finally {
            DatabaseTestSupport.deletePrescription(prescriptionId)
        }
    }

    @Test
    fun `medicine referenced by purchase history cannot be removed`() {
        DatabaseTestSupport.verifyConfiguration()

        val prescriptionId = UUID.randomUUID()
        val medicineId = UUID.randomUUID()
        val purchaseBatchId = UUID.randomUUID()
        val purchaseItemId = UUID.randomUUID()

        try {
            repository.createPrescription(
                DatabaseTestSupport.userA,
                newPrescriptionRequest(prescriptionId, medicineId),
            )

            repository.createPurchase(
                owner = DatabaseTestSupport.userA,
                prescriptionId = prescriptionId,
                request = PurchaseBatchRequest(
                    id = purchaseBatchId.toString(),
                    purchaseDate = "2026-12-12",
                    notes = "Integration test purchase",
                    items = listOf(
                        PurchaseItemRequest(
                            id = purchaseItemId.toString(),
                            prescriptionMedicineId = medicineId.toString(),
                            purchasedQuantity = 2.0,
                            unitPriceCentavos = 1250,
                            sortOrder = 0,
                        ),
                    ),
                ),
            )

            assertFailsWith<IllegalArgumentException> {
                repository.updatePrescription(
                    owner = DatabaseTestSupport.userA,
                    id = prescriptionId,
                    request = PrescriptionRequest(
                        id = prescriptionId.toString(),
                        physicianName = "Integration Test Physician",
                        prescriptionDate = "2026-12-12",
                        notes = "Attempted medicine removal",
                        medicines = emptyList(),
                    ),
                )
            }

            val purchases = repository.listPurchases(
                DatabaseTestSupport.userA,
                prescriptionId,
            )

            val remainingBatch = purchases.single {
                it.id == purchaseBatchId.toString()
            }

            assertEquals(1, remainingBatch.items.size)
            assertEquals(purchaseItemId.toString(), remainingBatch.items.single().id)
            assertEquals(medicineId.toString(), remainingBatch.items.single().prescriptionMedicineId)
        } finally {
            DatabaseTestSupport.deletePrescription(prescriptionId)
        }
    }
}
