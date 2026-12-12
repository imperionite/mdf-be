
package com.imperionite.mdfapi

import java.sql.Connection
import java.sql.SQLException
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DatabaseConstraintIntegrationTest {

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

    private fun insertValidPrescription(connection: Connection, prescriptionId: UUID, ownerId: UUID) {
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
            statement.setObject(1, prescriptionId)
            statement.setObject(2, ownerId)
            statement.setString(3, "Constraint Test Physician")
            statement.setDate(
                4,
                java.sql.Date.valueOf("2026-12-12"),
            )
            statement.setString(5, "Database constraint integration test")
            statement.executeUpdate()
        }
    }

    @Test
    fun `prescription rejects a blank physician name`() {
        DatabaseTestSupport.verifyConfiguration()

        val prescriptionId = UUID.randomUUID()

        val exception = assertFailsWith<SQLException> {
            withAccountConnection(DatabaseTestSupport.userA) { connection ->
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
                    statement.setObject(1, prescriptionId)
                    statement.setObject(2, DatabaseTestSupport.userA)
                    statement.setString(3, "   ")
                    statement.setDate(
                        4,
                        java.sql.Date.valueOf("2026-12-12"),
                    )
                    statement.setString(5, "Invalid blank physician name")
                    statement.executeUpdate()
                }
            }
        }

        assertEquals(
            "23514",
            exception.sqlState,
            "The physician name CHECK constraint should reject blank text.",
        )
    }

    @Test
    fun `prescription medicine rejects a non positive quantity`() {
        DatabaseTestSupport.verifyConfiguration()

        val prescriptionId = UUID.randomUUID()
        val medicineId = UUID.randomUUID()

        val exception = assertFailsWith<SQLException> {
            withAccountConnection(DatabaseTestSupport.userA) { connection ->
                insertValidPrescription(
                    connection,
                    prescriptionId,
                    DatabaseTestSupport.userA,
                )

                connection.prepareStatement(
                    """
                    INSERT INTO public.prescription_medicines (
                        id,
                        prescription_id,
                        medicine_name,
                        prescribed_quantity,
                        unit,
                        dosage,
                        dosage_regimen,
                        unit_price_centavos,
                        sort_order
                    )
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                ).use { statement ->
                    statement.setObject(1, medicineId)
                    statement.setObject(2, prescriptionId)
                    statement.setString(3, "Invalid Quantity Medicine")
                    statement.setBigDecimal(
                        4,
                        java.math.BigDecimal("-1.0"),
                    )
                    statement.setString(5, "tablet")
                    statement.setString(6, "1 tablet")
                    statement.setString(7, "Once daily")
                    statement.setLong(8, 1250)
                    statement.setInt(9, 0)
                    statement.executeUpdate()
                }
            }
        }

        assertEquals(
            "23514",
            exception.sqlState,
            "The prescribed quantity CHECK constraint should reject negative quantities.",
        )
    }

    @Test
    fun `prescription primary key rejects duplicate identifiers`() {
        DatabaseTestSupport.verifyConfiguration()

        val prescriptionId = UUID.randomUUID()

        val exception = assertFailsWith<SQLException> {
            withAccountConnection(DatabaseTestSupport.userA) { connection ->
                insertValidPrescription(
                    connection,
                    prescriptionId,
                    DatabaseTestSupport.userA,
                )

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
                    statement.setObject(1, prescriptionId)
                    statement.setObject(2, DatabaseTestSupport.userA)
                    statement.setString(3, "Duplicate Prescription")
                    statement.setDate(
                        4,
                        java.sql.Date.valueOf("2026-12-12"),
                    )
                    statement.setString(5, "Duplicate primary key test")
                    statement.executeUpdate()
                }
            }
        }

        assertEquals(
            "23505",
            exception.sqlState,
            "The prescription primary key should reject duplicate identifiers.",
        )
    }

    @Test
    fun `purchase item rejects a nonexistent prescription medicine`() {
        DatabaseTestSupport.verifyConfiguration()

        val prescriptionId = UUID.randomUUID()
        val purchaseBatchId = UUID.randomUUID()
        val purchaseItemId = UUID.randomUUID()
        val nonexistentMedicineId = UUID.randomUUID()

        val exception = assertFailsWith<SQLException> {
            withAccountConnection(DatabaseTestSupport.userA) { connection ->
                insertValidPrescription(
                    connection,
                    prescriptionId,
                    DatabaseTestSupport.userA,
                )

                connection.prepareStatement(
                    """
                    INSERT INTO public.purchase_batches (
                        id,
                        prescription_id,
                        purchase_date,
                        notes
                    )
                    VALUES (?, ?, ?, ?)
                    """.trimIndent(),
                ).use { statement ->
                    statement.setObject(1, purchaseBatchId)
                    statement.setObject(2, prescriptionId)
                    statement.setDate(
                        3,
                        java.sql.Date.valueOf("2026-12-12"),
                    )
                    statement.setString(4, "Foreign key integration test")
                    statement.executeUpdate()
                }

                connection.prepareStatement(
                    """
                    INSERT INTO public.purchase_batch_items (
                        id,
                        purchase_batch_id,
                        prescription_id,
                        prescription_medicine_id,
                        purchased_quantity,
                        unit_price_centavos,
                        sort_order
                    )
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                ).use { statement ->
                    statement.setObject(1, purchaseItemId)
                    statement.setObject(2, purchaseBatchId)
                    statement.setObject(3, prescriptionId)
                    statement.setObject(4, nonexistentMedicineId)
                    statement.setBigDecimal(
                        5,
                        java.math.BigDecimal("2.0"),
                    )
                    statement.setLong(6, 1250)
                    statement.setInt(7, 0)
                    statement.executeUpdate()
                }
            }
        }

        assertEquals(
            "23503",
            exception.sqlState,
            "The purchase item foreign key should reject a nonexistent prescription medicine.",
        )
    }
}
