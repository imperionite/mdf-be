package com.imperionite.mdfapi.repositories

import com.imperionite.mdfapi.database.AccountTransaction
import com.imperionite.mdfapi.models.*
import java.sql.Connection
import java.sql.Date
import java.util.UUID

class MdfRepository(private val tx: AccountTransaction) {
    fun listPrescriptions(owner: UUID): List<PrescriptionResponse> = tx.run(owner) { c ->
        c
            .prepareStatement(
                "SELECT id, physician_name, prescription_date, notes, revision FROM prescriptions WHERE deleted_at IS NULL ORDER BY prescription_date DESC",
            ).use { ps ->
                ps.executeQuery().use { rs ->
                    buildList {
                        while (rs.next()) {
                            add(
                                readPrescription(
                                    c,
                                    rs.getObject("id", UUID::class.java),
                                    rs.getString("physician_name"),
                                    rs.getDate("prescription_date").toString(),
                                    rs.getString("notes"),
                                    rs.getLong("revision"),
                                ),
                            )
                        }
                    }
                }
            }
    }

    fun getPrescription(owner: UUID, id: UUID): PrescriptionResponse? = tx.run(owner) { c ->
        c
            .prepareStatement(
                "SELECT id, physician_name, prescription_date, notes, revision FROM prescriptions WHERE id=? AND deleted_at IS NULL",
            ).use { ps ->
                ps.setObject(1, id)
                ps.executeQuery().use { rs ->
                    if (rs.next()) {
                        readPrescription(
                            c,
                            id,
                            rs.getString("physician_name"),
                            rs.getDate("prescription_date").toString(),
                            rs.getString("notes"),
                            rs.getLong("revision"),
                        )
                    } else {
                        null
                    }
                }
            }
    }

    fun createPrescription(owner: UUID, request: PrescriptionRequest): PrescriptionResponse = tx.run(owner) { c ->
        val id = UUID.fromString(request.id)
        c.prepareStatement("INSERT INTO prescriptions(id,owner_id,physician_name,prescription_date,notes) VALUES(?,?,?,?,?)").use { ps ->
            ps.setObject(1, id)
            ps.setObject(2, owner)
            ps.setString(3, request.physicianName)
            ps.setDate(4, Date.valueOf(request.prescriptionDate))
            ps.setString(5, request.notes)
            ps.executeUpdate()
        }
        replaceMedicines(c, id, request.medicines)
        recordSyncChange(c, "PRESCRIPTION", id, "UPSERT")
        readPrescription(c, id, request.physicianName, request.prescriptionDate, request.notes, 1)
    }

    fun updatePrescription(owner: UUID, id: UUID, request: PrescriptionRequest): PrescriptionResponse? = tx.run(owner) { c ->
        c
            .prepareStatement(
                "UPDATE prescriptions SET physician_name=?, prescription_date=?, notes=? WHERE id=? AND deleted_at IS NULL",
            ).use { ps ->
                ps.setString(1, request.physicianName)
                ps.setDate(2, Date.valueOf(request.prescriptionDate))
                ps.setString(3, request.notes)
                ps.setObject(4, id)
                if (ps.executeUpdate() ==
                    0
                ) {
                    return@run null
                }
            }
        replaceMedicines(c, id, request.medicines)
        c.prepareStatement("SELECT revision FROM prescriptions WHERE id=?").use { ps ->
            ps.setObject(1, id)
            ps.executeQuery().use { rs ->
                rs.next()
                val revision = rs.getLong(1)
                recordSyncChange(c, "PRESCRIPTION", id, "UPSERT")
                readPrescription(c, id, request.physicianName, request.prescriptionDate, request.notes, revision)
            }
        }
    }

    fun deletePrescription(owner: UUID, id: UUID): Boolean = tx.run(owner) { c ->
        if (!lockActivePrescription(c, id)) return@run false

        // Child aggregates are tombstoned and recorded before the parent.
        // Their purchase items remain intact as historical records.
        val activeBatchIds = c.prepareStatement(
            "SELECT id FROM purchase_batches WHERE prescription_id=? AND deleted_at IS NULL ORDER BY id FOR UPDATE",
        ).use { ps ->
            ps.setObject(1, id)
            ps.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.getObject("id", UUID::class.java)) }
            }
        }
        activeBatchIds.forEach { batchId ->
            val batchDeleted = c.prepareStatement(
                "UPDATE purchase_batches SET deleted_at=NOW() WHERE id=? AND deleted_at IS NULL",
            ).use { ps ->
                ps.setObject(1, batchId)
                ps.executeUpdate() == 1
            }
            if (batchDeleted) recordSyncChange(c, "PURCHASE_BATCH", batchId, "DELETE")
        }

        val deleted = c.prepareStatement(
            "UPDATE prescriptions SET deleted_at=NOW() WHERE id=? AND deleted_at IS NULL",
        ).use { ps ->
            ps.setObject(1, id)
            ps.executeUpdate() == 1
        }
        if (deleted) recordSyncChange(c, "PRESCRIPTION", id, "DELETE")
        deleted
    }

    fun listPurchases(owner: UUID, prescriptionId: UUID): List<PurchaseBatchResponse> = tx.run(owner) { c ->
        if (!ownsPrescription(c, prescriptionId)) return@run emptyList()
        c
            .prepareStatement(
                "SELECT id,purchase_date,notes,revision FROM purchase_batches WHERE prescription_id=? AND deleted_at IS NULL ORDER BY purchase_date DESC",
            ).use { ps ->
                ps.setObject(1, prescriptionId)
                ps.executeQuery().use { rs ->
                    buildList {
                        while (rs.next()) {
                            val id = rs.getObject("id", UUID::class.java)
                            add(
                                readBatch(
                                    c,
                                    id,
                                    prescriptionId,
                                    rs.getDate("purchase_date").toString(),
                                    rs.getString("notes"),
                                    rs.getLong("revision"),
                                ),
                            )
                        }
                    }
                }
            }
    }

    fun createPurchase(owner: UUID, prescriptionId: UUID, request: PurchaseBatchRequest): PurchaseBatchResponse = tx.run(owner) { c ->
        require(lockActivePrescription(c, prescriptionId)) { "Prescription not found." }
        val id = UUID.fromString(request.id)
        c.prepareStatement("INSERT INTO purchase_batches(id,prescription_id,purchase_date,notes) VALUES(?,?,?,?)").use { ps ->
            ps.setObject(1, id)
            ps.setObject(2, prescriptionId)
            ps.setDate(3, Date.valueOf(request.purchaseDate))
            ps.setString(4, request.notes)
            ps.executeUpdate()
        }
        request.items.forEach { item ->
            c
                .prepareStatement(
                    "INSERT INTO purchase_batch_items(id,purchase_batch_id,prescription_id,prescription_medicine_id,purchased_quantity,unit_price_centavos,sort_order) VALUES(?,?,?,?,?,?,?)",
                ).use { ps ->
                    ps.setObject(1, UUID.fromString(item.id))
                    ps.setObject(2, id)
                    ps.setObject(3, prescriptionId)
                    ps.setObject(4, UUID.fromString(item.prescriptionMedicineId))
                    ps.setDouble(5, item.purchasedQuantity)
                    ps.setLong(6, item.unitPriceCentavos)
                    ps.setInt(7, item.sortOrder)
                    ps.executeUpdate()
                }
        }
        recordSyncChange(c, "PURCHASE_BATCH", id, "UPSERT")
        readBatch(c, id, prescriptionId, request.purchaseDate, request.notes, 1)
    }

    fun deletePurchase(owner: UUID, prescriptionId: UUID, batchId: UUID): Boolean = tx.run(owner) { c ->
        c.prepareStatement(
            "UPDATE purchase_batches SET deleted_at=NOW() WHERE id=? AND prescription_id=? AND deleted_at IS NULL",
        ).use { ps ->
            ps.setObject(1, batchId)
            ps.setObject(2, prescriptionId)
            val deleted = ps.executeUpdate() == 1
            if (deleted) recordSyncChange(c, "PURCHASE_BATCH", batchId, "DELETE")
            deleted
        }
    }

    private fun recordSyncChange(c: Connection, aggregateType: String, aggregateId: UUID, changeType: String) {
        c.prepareStatement("SELECT private.record_sync_change(?, ?, ?)").use { ps ->
            ps.setString(1, aggregateType)
            ps.setObject(2, aggregateId)
            ps.setString(3, changeType)
            ps.executeQuery().use { rs -> check(rs.next()) { "Sync change allocation failed." } }
        }
    }

    private fun ownsPrescription(c: Connection, id: UUID): Boolean =
        c.prepareStatement("SELECT 1 FROM prescriptions WHERE id=? AND deleted_at IS NULL").use { ps ->
            ps.setObject(1, id)
            ps.executeQuery().use { it.next() }
        }

    private fun lockActivePrescription(c: Connection, id: UUID): Boolean =
        c.prepareStatement("SELECT 1 FROM prescriptions WHERE id=? AND deleted_at IS NULL FOR UPDATE").use { ps ->
            ps.setObject(1, id)
            ps.executeQuery().use { it.next() }
        }

    private fun replaceMedicines(c: Connection, prescriptionId: UUID, items: List<MedicineRequest>) {
        // Update existing UUIDs in place so purchase items keep their medicine references.
        // New UUIDs are inserted; medicine rows omitted from the request are removed.
        items.forEach { m ->
            val medicineId = UUID.fromString(m.id)
            val updated =
                c
                    .prepareStatement(
                        "UPDATE prescription_medicines SET medicine_name=?, prescribed_quantity=?, unit=?, dosage=?, dosage_regimen=?, unit_price_centavos=?, sort_order=? WHERE id=? AND prescription_id=?",
                    ).use { ps ->
                        ps.setString(1, m.medicineName)
                        ps.setDouble(2, m.prescribedQuantity)
                        ps.setString(3, m.unit)
                        ps.setString(4, m.dosage)
                        ps.setString(5, m.dosageRegimen)
                        ps.setLong(6, m.unitPriceCentavos)
                        ps.setInt(7, m.sortOrder)
                        ps.setObject(8, medicineId)
                        ps.setObject(9, prescriptionId)
                        ps.executeUpdate()
                    }
            if (updated == 0) {
                c
                    .prepareStatement(
                        "INSERT INTO prescription_medicines(id,prescription_id,medicine_name,prescribed_quantity,unit,dosage,dosage_regimen,unit_price_centavos,sort_order) VALUES(?,?,?,?,?,?,?,?,?)",
                    ).use { ps ->
                        ps.setObject(1, medicineId)
                        ps.setObject(2, prescriptionId)
                        ps.setString(3, m.medicineName)
                        ps.setDouble(4, m.prescribedQuantity)
                        ps.setString(5, m.unit)
                        ps.setString(6, m.dosage)
                        ps.setString(7, m.dosageRegimen)
                        ps.setLong(8, m.unitPriceCentavos)
                        ps.setInt(9, m.sortOrder)
                        ps.executeUpdate()
                    }
            }
        }
        val retainedIds = items.map { UUID.fromString(it.id) }
        val referencedCount = if (retainedIds.isEmpty()) {
            c.prepareStatement(
                "SELECT COUNT(*) FROM purchase_batch_items pbi JOIN prescription_medicines pm ON pm.id=pbi.prescription_medicine_id WHERE pm.prescription_id=?",
            ).use { ps ->
                ps.setObject(1, prescriptionId)
                ps.executeQuery().use { rs ->
                    rs.next()
                    rs.getLong(1)
                }
            }
        } else {
            val placeholders = retainedIds.joinToString(",") { "?" }
            c.prepareStatement(
                "SELECT COUNT(*) FROM purchase_batch_items pbi JOIN prescription_medicines pm ON pm.id=pbi.prescription_medicine_id WHERE pm.prescription_id=? AND pm.id NOT IN ($placeholders)",
            ).use { ps ->
                ps.setObject(1, prescriptionId)
                retainedIds.forEachIndexed { index, medicineId -> ps.setObject(index + 2, medicineId) }
                ps.executeQuery().use { rs ->
                    rs.next()
                    rs.getLong(1)
                }
            }
        }
        require(referencedCount == 0L) {
            "A medicine referenced by purchase history cannot be removed. Keep the medicine in the prescription to preserve historical records."
        }

        if (retainedIds.isEmpty()) {
            c.prepareStatement("DELETE FROM prescription_medicines WHERE prescription_id=?").use {
                it.setObject(1, prescriptionId)
                it.executeUpdate()
            }
        } else {
            val placeholders = retainedIds.joinToString(",") { "?" }
            c.prepareStatement("DELETE FROM prescription_medicines WHERE prescription_id=? AND id NOT IN ($placeholders)").use { ps ->
                ps.setObject(1, prescriptionId)
                retainedIds.forEachIndexed { index, medicineId -> ps.setObject(index + 2, medicineId) }
                ps.executeUpdate()
            }
        }
    }

    private fun readPrescription(
        c: Connection,
        id: UUID,
        name: String,
        date: String,
        notes: String,
        revision: Long,
    ): PrescriptionResponse {
        val meds =
            c
                .prepareStatement(
                    "SELECT id,medicine_name,prescribed_quantity,unit,dosage,dosage_regimen,unit_price_centavos,sort_order FROM prescription_medicines WHERE prescription_id=? ORDER BY sort_order",
                ).use { ps ->
                    ps.setObject(1, id)
                    ps.executeQuery().use { rs ->
                        buildList {
                            while (rs.next()) {
                                add(
                                    MedicineResponse(
                                        rs.getObject("id", UUID::class.java).toString(),
                                        rs.getString("medicine_name"),
                                        rs.getDouble("prescribed_quantity"),
                                        rs.getString("unit"),
                                        rs.getString("dosage"),
                                        rs.getString("dosage_regimen"),
                                        rs.getLong("unit_price_centavos"),
                                        rs.getInt("sort_order"),
                                    ),
                                )
                            }
                        }
                    }
                }
        return PrescriptionResponse(id.toString(), name, date, notes, revision, meds)
    }

    private fun readBatch(
        c: Connection,
        id: UUID,
        prescriptionId: UUID,
        date: String,
        notes: String,
        revision: Long,
    ): PurchaseBatchResponse {
        val items =
            c
                .prepareStatement(
                    "SELECT id,prescription_medicine_id,purchased_quantity,unit_price_centavos,sort_order FROM purchase_batch_items WHERE purchase_batch_id=? ORDER BY sort_order",
                ).use { ps ->
                    ps.setObject(1, id)
                    ps.executeQuery().use { rs ->
                        buildList {
                            while (rs.next()) {
                                add(
                                    PurchaseItemResponse(
                                        rs.getObject("id", UUID::class.java).toString(),
                                        rs.getObject("prescription_medicine_id", UUID::class.java).toString(),
                                        rs.getDouble("purchased_quantity"),
                                        rs.getLong("unit_price_centavos"),
                                        rs.getInt("sort_order"),
                                    ),
                                )
                            }
                        }
                    }
                }
        return PurchaseBatchResponse(id.toString(), prescriptionId.toString(), date, notes, revision, items)
    }
}
