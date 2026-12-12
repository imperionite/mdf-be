
package com.imperionite.mdfapi

import com.imperionite.mdfapi.database.AccountTransaction
import com.imperionite.mdfapi.models.MedicineRequest
import com.imperionite.mdfapi.models.PrescriptionRequest
import com.imperionite.mdfapi.models.PurchaseBatchRequest
import com.imperionite.mdfapi.models.PurchaseItemRequest
import com.imperionite.mdfapi.repositories.MdfRepository
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountIsolationIntegrationTest {

    private val repository by lazy {
        MdfRepository(AccountTransaction(DatabaseTestSupport.appDataSource))
    }

    private fun newPrescriptionRequest(prescriptionId: UUID, medicineId: UUID) = PrescriptionRequest(
        id = prescriptionId.toString(),
        physicianName = "Isolation Test Physician",
        prescriptionDate = "2026-12-12",
        notes = "Account isolation integration test",
        medicines = listOf(
            MedicineRequest(
                id = medicineId.toString(),
                medicineName = "Isolation Test Medicine",
                prescribedQuantity = 10.0,
                unit = "tablet",
                dosage = "1 tablet",
                dosageRegimen = "Once daily",
                unitPriceCentavos = 1250,
                sortOrder = 0,
            ),
        ),
    )

    private fun <T> withAccountConnection(ownerId: UUID, block: (Connection) -> T): T {
        DatabaseTestSupport.appDataSource.connection.use { connection ->
            connection.autoCommit = false

            try {
                connection.prepareStatement(
                    "SELECT set_config('app.current_user_id', ?, true)",
                ).use { statement ->
                    statement.setString(1, ownerId.toString())
                    statement.execute()
                }

                return block(connection)
            } finally {
                connection.rollback()
            }
        }
    }

    @Test
    fun `another account cannot read update or delete an owned prescription`() {
        DatabaseTestSupport.verifyConfiguration()

        val prescriptionId = UUID.randomUUID()
        val medicineId = UUID.randomUUID()

        try {
            val created = repository.createPrescription(
                DatabaseTestSupport.userA,
                newPrescriptionRequest(prescriptionId, medicineId),
            )

            assertEquals(prescriptionId.toString(), created.id)

            withAccountConnection(DatabaseTestSupport.userB) { connection ->

                val visibleCount = connection.prepareStatement(
                    """
                    SELECT COUNT(*)
                    FROM public.prescriptions
                    WHERE id = ?
                    """.trimIndent(),
                ).use { statement ->
                    statement.setObject(1, prescriptionId)

                    statement.executeQuery().use { result ->
                        result.next()
                        result.getInt(1)
                    }
                }

                assertEquals(
                    0,
                    visibleCount,
                    "Account B must not be able to read Account A's prescription.",
                )

                val updatedRows = connection.prepareStatement(
                    """
                    UPDATE public.prescriptions
                    SET physician_name = ?
                    WHERE id = ?
                    """.trimIndent(),
                ).use { statement ->
                    statement.setString(1, "Unauthorized Modification")
                    statement.setObject(2, prescriptionId)
                    statement.executeUpdate()
                }

                assertEquals(
                    0,
                    updatedRows,
                    "Account B must not be able to update Account A's prescription.",
                )

                val deletedRows = connection.prepareStatement(
                    """
                    DELETE FROM public.prescriptions
                    WHERE id = ?
                    """.trimIndent(),
                ).use { statement ->
                    statement.setObject(1, prescriptionId)
                    statement.executeUpdate()
                }

                assertEquals(
                    0,
                    deletedRows,
                    "Account B must not be able to delete Account A's prescription.",
                )

                val ownershipSpoofingId = UUID.randomUUID()

                val exception = assertFailsWith<SQLException> {
                    connection.prepareStatement(
                        """
                        INSERT INTO public.prescriptions (
                            id,
                            owner_id,
                            physician_name,
                            prescription_date,
                            notes
                        )
                        VALUES (?, ?, ?, ?, ?)
                        """.trimIndent(),
                    ).use { statement ->
                        statement.setObject(1, ownershipSpoofingId)
                        statement.setObject(2, DatabaseTestSupport.userA)
                        statement.setString(3, "Spoofed Prescription")
                        statement.setDate(
                            4,
                            java.sql.Date.valueOf("2026-12-12"),
                        )
                        statement.setString(5, "Unauthorized ownership attempt")
                        statement.executeUpdate()
                    }
                }

                assertEquals(
                    "42501",
                    exception.sqlState,
                    "RLS should reject an attempt by Account B to insert data owned by Account A.",
                )
            }

            val ownerRecord = repository.getPrescription(
                DatabaseTestSupport.userA,
                prescriptionId,
            )

            assertNotNull(ownerRecord)
            assertEquals(
                "Isolation Test Physician",
                ownerRecord.physicianName,
                "Account A's original prescription must remain unchanged.",
            )
        } finally {
            DatabaseTestSupport.deletePrescription(prescriptionId)
        }
    }

    @Test
    fun `another account cannot access owned purchase records`() {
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
                    notes = "Account isolation purchase test",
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

            val ownerPurchases = repository.listPurchases(
                DatabaseTestSupport.userA,
                prescriptionId,
            )

            assertTrue(
                ownerPurchases.any { it.id == purchaseBatchId.toString() },
                "Account A should be able to access its own purchase batch.",
            )

            val otherAccountPurchases = repository.listPurchases(
                DatabaseTestSupport.userB,
                prescriptionId,
            )

            assertTrue(
                otherAccountPurchases.none { it.id == purchaseBatchId.toString() },
                "Account B must not be able to access Account A's purchase batch.",
            )

            val otherAccountPrescription = repository.getPrescription(
                DatabaseTestSupport.userB,
                prescriptionId,
            )

            assertNull(
                otherAccountPrescription,
                "Account B must not be able to access the prescription associated with the purchase.",
            )
        } finally {
            DatabaseTestSupport.deletePrescription(prescriptionId)
        }
    }
}
