package com.imperionite.mdfapi.repositories

import com.imperionite.mdfapi.database.AccountTransaction
import com.imperionite.mdfapi.models.MedicineSyncPayload
import com.imperionite.mdfapi.models.PrescriptionSyncPayload
import com.imperionite.mdfapi.models.PurchaseBatchSyncPayload
import com.imperionite.mdfapi.models.SyncAggregateType
import com.imperionite.mdfapi.models.SyncChangeResponse
import com.imperionite.mdfapi.models.SyncChangeType
import com.imperionite.mdfapi.models.SyncLimits
import com.imperionite.mdfapi.models.SyncOperationRequest
import com.imperionite.mdfapi.models.SyncOperationResult
import com.imperionite.mdfapi.models.SyncOperationStatus
import com.imperionite.mdfapi.models.SyncOperationType
import com.imperionite.mdfapi.models.SyncPullResponse
import com.imperionite.mdfapi.models.SyncPushResponse
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import java.util.UUID

class SyncRepository(private val tx: AccountTransaction) {
    fun pull(owner: UUID, afterChangeId: Long, pageSize: Int): SyncPullResponse {
        require(afterChangeId >= 0) { "afterChangeId must be zero or greater." }
        require(pageSize in 1..SyncLimits.MAX_PULL_PAGE_SIZE) {
            "pageSize must be between 1 and ${SyncLimits.MAX_PULL_PAGE_SIZE}."
        }

        return tx.run(owner) { connection ->
            val rows = connection.prepareStatement(
                """
                SELECT change_id, aggregate_type, aggregate_id, change_type,
                       aggregate_revision, payload, created_at
                  FROM public.sync_changes
                 WHERE owner_id = private.current_user_id()
                   AND change_id > ?
                 ORDER BY change_id ASC
                 LIMIT ?
                """.trimIndent(),
            ).use { statement ->
                statement.setLong(1, afterChangeId)
                statement.setInt(2, pageSize + 1)
                statement.executeQuery().use { result ->
                    buildList {
                        while (result.next()) {
                            val payloadText = result.getString("payload")
                            add(
                                SyncChangeResponse(
                                    changeId = result.getLong("change_id"),
                                    aggregateType = SyncAggregateType.valueOf(result.getString("aggregate_type")),
                                    aggregateId = result.getObject("aggregate_id", UUID::class.java).toString(),
                                    changeType = SyncChangeType.valueOf(result.getString("change_type")),
                                    aggregateRevision = result.getLong("aggregate_revision"),
                                    payload = payloadText?.let { Json.parseToJsonElement(it) },
                                    createdAt = result.getTimestamp("created_at").toInstant().toString(),
                                ),
                            )
                        }
                    }
                }
            }

            val hasMore = rows.size > pageSize
            val changes = rows.take(pageSize)
            val nextCursor = changes.lastOrNull()?.changeId ?: afterChangeId
            SyncPullResponse(changes = changes, nextCursor = nextCursor, hasMore = hasMore)
        }
    }

    fun processOperation(owner: UUID, operation: SyncOperationRequest): SyncOperationResult {
        val operationId = runCatching { UUID.fromString(operation.operationId) }.getOrNull()
            ?: return rejected(operation, "INVALID_OPERATION_ID", "operationId must be a UUID.")
        val aggregateId = runCatching { UUID.fromString(operation.aggregateId) }.getOrNull()
            ?: return rejected(operation, "INVALID_AGGREGATE_ID", "aggregateId must be a UUID.")
        val payloadHash = sha256(operationFingerprint(operation))

        return tx.run(owner) { connection ->
            // Serialize retries of the same operation ID, including concurrent requests.
            connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))").use { statement ->
                statement.setString(1, "$owner:$operationId")
                statement.execute()
            }

            val previous = connection.prepareStatement(
                "SELECT payload_hash, response_body::TEXT FROM public.sync_operations WHERE owner_id=? AND operation_id=?",
            ).use { statement ->
                statement.setObject(1, owner)
                statement.setObject(2, operationId)
                statement.executeQuery().use { result ->
                    if (result.next()) {
                        result.getString(1) to Json.decodeFromString<SyncOperationResult>(result.getString(2))
                    } else {
                        null
                    }
                }
            }

            if (previous != null) {
                if (previous.first != payloadHash) {
                    return@run rejected(operation, "OPERATION_ID_REUSED", "operationId was already used with a different payload.")
                }
                return@run previous.second.copy(replayed = true)
            }

            // Serialize operations for the same aggregate, including first-time creates
            // where no database row exists yet to lock with SELECT FOR UPDATE.
            connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 1))").use { statement ->
                statement.setString(1, "$owner:${operation.aggregateType}:$aggregateId")
                statement.execute()
            }

            val savepoint = connection.setSavepoint()
            val result = try {
                val expectedRevision = operation.expectedRevision
                    ?: throw IllegalArgumentException("expectedRevision is required.")
                require(expectedRevision >= 0) { "expectedRevision must be zero or greater." }

                val serverRevision = when (operation.operationType) {
                    SyncOperationType.UPSERT ->
                        applyUpsert(connection, owner, operation, aggregateId, expectedRevision)
                    SyncOperationType.DELETE -> {
                        require(operation.aggregate == null) { "DELETE operations must not include an aggregate payload." }
                        applyDelete(connection, operation.aggregateType, aggregateId, expectedRevision)
                    }
                }
                SyncOperationResult(
                    operationId = operation.operationId,
                    aggregateType = operation.aggregateType,
                    aggregateId = operation.aggregateId,
                    status = SyncOperationStatus.APPLIED,
                    serverRevision = serverRevision,
                )
            } catch (error: RevisionConflict) {
                connection.rollback(savepoint)
                SyncOperationResult(
                    operationId = operation.operationId,
                    aggregateType = operation.aggregateType,
                    aggregateId = operation.aggregateId,
                    status = SyncOperationStatus.CONFLICT,
                    serverRevision = error.serverRevision,
                    errorCode = "REVISION_CONFLICT",
                    message = "The aggregate has changed on the server.",
                )
            } catch (error: Exception) {
                connection.rollback(savepoint)
                SyncOperationResult(
                    operationId = operation.operationId,
                    aggregateType = operation.aggregateType,
                    aggregateId = operation.aggregateId,
                    status = SyncOperationStatus.REJECTED,
                    errorCode = if (error is java.sql.SQLException) "DATA_INTEGRITY_VIOLATION" else "INVALID_OPERATION",
                    message = if (error is java.sql.SQLException) {
                        "The operation violates a data integrity rule."
                    } else {
                        error.message?.take(300) ?: "The operation was rejected."
                    },
                )
            } finally {
                runCatching { connection.releaseSavepoint(savepoint) }
            }

            connection.prepareStatement(
                """INSERT INTO public.sync_operations(
                    owner_id, operation_id, aggregate_type, aggregate_id,
                    operation_type, payload_hash, response_body, processed_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?::JSONB, NOW())
                """.trimIndent(),
            ).use { statement ->
                statement.setObject(1, owner)
                statement.setObject(2, operationId)
                statement.setString(3, operation.aggregateType.name)
                statement.setObject(4, aggregateId)
                statement.setString(5, operation.operationType.name)
                statement.setString(6, payloadHash)
                statement.setString(7, Json.encodeToString(result))
                statement.executeUpdate()
            }
            result
        }
    }

    private fun applyUpsert(
        connection: java.sql.Connection,
        owner: UUID,
        operation: SyncOperationRequest,
        aggregateId: UUID,
        expectedRevision: Long,
    ): Long {
        val payload = operation.aggregate ?: throw IllegalArgumentException("UPSERT operations require a complete aggregate payload.")
        return when (operation.aggregateType) {
            SyncAggregateType.PRESCRIPTION -> {
                val data = Json.decodeFromJsonElement<PrescriptionSyncPayload>(payload)
                require(UUID.fromString(data.id) == aggregateId) { "Aggregate payload ID does not match aggregateId." }
                require(data.medicines.map { it.id }.distinct().size == data.medicines.size) {
                    "Medicine IDs must be unique within a prescription."
                }
                val current = readRevision(connection, "public.prescriptions", aggregateId, owner)
                if (current == null) {
                    val deletedRevision = readRevision(connection, "public.prescriptions", aggregateId, owner, includeDeleted = true)
                    if (deletedRevision != null) throw RevisionConflict(deletedRevision)
                }
                checkExpectedRevision(expectedRevision, current)
                if (current == null) {
                    connection.prepareStatement(
                        "INSERT INTO public.prescriptions(id, owner_id, physician_name, prescription_date, notes) VALUES (?, ?, ?, ?, ?)",
                    ).use { statement ->
                        statement.setObject(1, aggregateId)
                        statement.setObject(2, owner)
                        statement.setString(3, data.physicianName)
                        statement.setDate(4, java.sql.Date.valueOf(data.prescriptionDate))
                        statement.setString(5, data.notes)
                        statement.executeUpdate()
                    }
                } else {
                    connection.prepareStatement(
                        """UPDATE public.prescriptions
                            SET physician_name=?, prescription_date=?, notes=?
                          WHERE id=? AND owner_id=? AND deleted_at IS NULL
                        """.trimIndent(),
                    ).use { statement ->
                        statement.setString(1, data.physicianName)
                        statement.setDate(2, java.sql.Date.valueOf(data.prescriptionDate))
                        statement.setString(3, data.notes)
                        statement.setObject(4, aggregateId)
                        statement.setObject(5, owner)
                        check(statement.executeUpdate() == 1) { "Prescription is not available for update." }
                    }
                }
                replacePrescriptionMedicines(connection, aggregateId, data.medicines)
                val revision = readRevision(connection, "public.prescriptions", aggregateId, owner)!!
                recordChange(connection, "PRESCRIPTION", aggregateId, "UPSERT")
                revision
            }
            SyncAggregateType.PURCHASE_BATCH -> {
                val data = Json.decodeFromJsonElement<PurchaseBatchSyncPayload>(payload)
                require(UUID.fromString(data.id) == aggregateId) { "Aggregate payload ID does not match aggregateId." }
                require(data.items.map { it.id }.distinct().size == data.items.size) { "Purchase item IDs must be unique within a batch." }
                val prescriptionId = UUID.fromString(data.prescriptionId)
                require(ownsActivePrescription(connection, owner, prescriptionId)) { "Parent prescription was not found for this account." }
                val current = readRevision(connection, "public.purchase_batches", aggregateId, null)
                if (current == null) {
                    val deletedRevision = readRevision(
                        connection,
                        "public.purchase_batches",
                        aggregateId,
                        null,
                        includeDeleted = true,
                    )
                    if (deletedRevision != null) throw RevisionConflict(deletedRevision)
                }
                checkExpectedRevision(expectedRevision, current)
                if (current == null) {
                    connection.prepareStatement(
                        "INSERT INTO public.purchase_batches(id, prescription_id, purchase_date, notes) VALUES (?, ?, ?, ?)",
                    ).use { statement ->
                        statement.setObject(1, aggregateId)
                        statement.setObject(2, prescriptionId)
                        statement.setDate(3, java.sql.Date.valueOf(data.purchaseDate))
                        statement.setString(4, data.notes)
                        statement.executeUpdate()
                    }
                } else {
                    val existingParent = connection.prepareStatement(
                        "SELECT prescription_id FROM public.purchase_batches WHERE id=?",
                    ).use { statement ->
                        statement.setObject(1, aggregateId)
                        statement.executeQuery().use { result ->
                            result.next()
                            result.getObject(1, UUID::class.java)
                        }
                    }
                    require(existingParent == prescriptionId) { "A purchase batch cannot be moved to another prescription." }
                    connection.prepareStatement(
                        "UPDATE public.purchase_batches SET purchase_date=?, notes=? WHERE id=? AND deleted_at IS NULL",
                    ).use { statement ->
                        statement.setDate(1, java.sql.Date.valueOf(data.purchaseDate))
                        statement.setString(2, data.notes)
                        statement.setObject(3, aggregateId)
                        check(statement.executeUpdate() == 1) { "Purchase batch is not available for update." }
                    }
                    connection.prepareStatement("DELETE FROM public.purchase_batch_items WHERE purchase_batch_id=?").use { statement ->
                        statement.setObject(1, aggregateId)
                        statement.executeUpdate()
                    }
                }
                data.items.forEach { item ->
                    connection.prepareStatement(
                        """INSERT INTO public.purchase_batch_items(
                            id, purchase_batch_id, prescription_id, prescription_medicine_id,
                            purchased_quantity, unit_price_centavos, sort_order
                        ) VALUES (?, ?, ?, ?, ?, ?, ?)
                        """.trimIndent(),
                    ).use { statement ->
                        statement.setObject(1, UUID.fromString(item.id))
                        statement.setObject(2, aggregateId)
                        statement.setObject(3, prescriptionId)
                        statement.setObject(4, UUID.fromString(item.prescriptionMedicineId))
                        statement.setDouble(5, item.purchasedQuantity)
                        statement.setLong(6, item.unitPriceCentavos)
                        statement.setInt(7, item.sortOrder)
                        statement.executeUpdate()
                    }
                }
                val revision = readRevision(connection, "public.purchase_batches", aggregateId, null)!!
                recordChange(connection, "PURCHASE_BATCH", aggregateId, "UPSERT")
                revision
            }
        }
    }

    private fun applyDelete(
        connection: java.sql.Connection,
        aggregateType: SyncAggregateType,
        aggregateId: UUID,
        expectedRevision: Long,
    ): Long = when (aggregateType) {
        SyncAggregateType.PRESCRIPTION -> {
            val owner = connection.prepareStatement("SELECT private.current_user_id()").use { statement ->
                statement.executeQuery().use { result ->
                    result.next()
                    result.getObject(1, UUID::class.java)
                }
            }
            val current = readRevision(connection, "public.prescriptions", aggregateId, owner)
            if (current == null) {
                val deletedRevision = readRevision(connection, "public.prescriptions", aggregateId, owner, includeDeleted = true)
                if (deletedRevision != null) throw RevisionConflict(deletedRevision)
                checkExpectedRevision(expectedRevision, null)
                throw IllegalArgumentException("Prescription was not found.")
            }
            checkExpectedRevision(expectedRevision, current)
            val batches = connection.prepareStatement(
                "SELECT id FROM public.purchase_batches WHERE prescription_id=? AND deleted_at IS NULL ORDER BY id FOR UPDATE",
            ).use { statement ->
                statement.setObject(1, aggregateId)
                statement.executeQuery().use { result ->
                    buildList { while (result.next()) add(result.getObject(1, UUID::class.java)) }
                }
            }
            batches.forEach { batchId ->
                val batchDeleted = connection.prepareStatement(
                    "UPDATE public.purchase_batches SET deleted_at=NOW() WHERE id=? AND deleted_at IS NULL",
                ).use { statement ->
                    statement.setObject(1, batchId)
                    statement.executeUpdate() == 1
                }
                if (batchDeleted) recordChange(connection, "PURCHASE_BATCH", batchId, "DELETE")
            }
            connection.prepareStatement(
                "UPDATE public.prescriptions SET deleted_at=NOW() WHERE id=? AND deleted_at IS NULL",
            ).use { statement ->
                statement.setObject(1, aggregateId)
                statement.executeUpdate()
            }
            recordChange(connection, "PRESCRIPTION", aggregateId, "DELETE")
            current + 1
        }
        SyncAggregateType.PURCHASE_BATCH -> {
            val current = readRevision(connection, "public.purchase_batches", aggregateId, null)
            if (current == null) {
                val deletedRevision = readRevision(
                    connection,
                    "public.purchase_batches",
                    aggregateId,
                    null,
                    includeDeleted = true,
                )
                if (deletedRevision != null) throw RevisionConflict(deletedRevision)
                checkExpectedRevision(expectedRevision, null)
                throw IllegalArgumentException("Purchase batch was not found.")
            }
            checkExpectedRevision(expectedRevision, current)
            connection.prepareStatement(
                "UPDATE public.purchase_batches SET deleted_at=NOW() WHERE id=? AND deleted_at IS NULL",
            ).use { statement ->
                statement.setObject(1, aggregateId)
                statement.executeUpdate()
            }
            recordChange(connection, "PURCHASE_BATCH", aggregateId, "DELETE")
            current + 1
        }
    }

    private fun replacePrescriptionMedicines(connection: java.sql.Connection, prescriptionId: UUID, medicines: List<MedicineSyncPayload>) {
        medicines.forEach { medicine ->
            val medicineId = UUID.fromString(medicine.id)
            val updated = connection.prepareStatement(
                """UPDATE public.prescription_medicines
                      SET medicine_name=?, prescribed_quantity=?, unit=?, dosage=?, dosage_regimen=?,
                          unit_price_centavos=?, sort_order=?
                    WHERE id=? AND prescription_id=?
                """.trimIndent(),
            ).use { statement ->
                statement.setString(1, medicine.medicineName)
                statement.setDouble(2, medicine.prescribedQuantity)
                statement.setString(3, medicine.unit)
                statement.setString(4, medicine.dosage)
                statement.setString(5, medicine.dosageRegimen)
                statement.setLong(6, medicine.unitPriceCentavos)
                statement.setInt(7, medicine.sortOrder)
                statement.setObject(8, medicineId)
                statement.setObject(9, prescriptionId)
                statement.executeUpdate()
            }
            if (updated == 0) {
                connection.prepareStatement(
                    """INSERT INTO public.prescription_medicines(
                        id, prescription_id, medicine_name, prescribed_quantity, unit,
                        dosage, dosage_regimen, unit_price_centavos, sort_order
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                ).use { statement ->
                    statement.setObject(1, medicineId)
                    statement.setObject(2, prescriptionId)
                    statement.setString(3, medicine.medicineName)
                    statement.setDouble(4, medicine.prescribedQuantity)
                    statement.setString(5, medicine.unit)
                    statement.setString(6, medicine.dosage)
                    statement.setString(7, medicine.dosageRegimen)
                    statement.setLong(8, medicine.unitPriceCentavos)
                    statement.setInt(9, medicine.sortOrder)
                    statement.executeUpdate()
                }
            }
        }

        val retainedIds = medicines.map { UUID.fromString(it.id) }
        val removedReferences = if (retainedIds.isEmpty()) {
            connection.prepareStatement(
                """SELECT COUNT(*)
                     FROM public.purchase_batch_items pbi
                     JOIN public.prescription_medicines pm ON pm.id=pbi.prescription_medicine_id
                    WHERE pm.prescription_id=?
                """.trimIndent(),
            ).use { statement ->
                statement.setObject(1, prescriptionId)
                statement.executeQuery().use { result ->
                    result.next()
                    result.getLong(1)
                }
            }
        } else {
            val placeholders = retainedIds.joinToString(",") { "?" }
            connection.prepareStatement(
                """SELECT COUNT(*)
                     FROM public.purchase_batch_items pbi
                     JOIN public.prescription_medicines pm ON pm.id=pbi.prescription_medicine_id
                    WHERE pm.prescription_id=? AND pm.id NOT IN ($placeholders)
                """.trimIndent(),
            ).use { statement ->
                statement.setObject(1, prescriptionId)
                retainedIds.forEachIndexed { index, id -> statement.setObject(index + 2, id) }
                statement.executeQuery().use { result ->
                    result.next()
                    result.getLong(1)
                }
            }
        }
        require(removedReferences == 0L) { "A medicine referenced by purchase history cannot be removed." }

        if (retainedIds.isEmpty()) {
            connection.prepareStatement("DELETE FROM public.prescription_medicines WHERE prescription_id=?").use { statement ->
                statement.setObject(1, prescriptionId)
                statement.executeUpdate()
            }
        } else {
            val placeholders = retainedIds.joinToString(",") { "?" }
            connection.prepareStatement(
                "DELETE FROM public.prescription_medicines WHERE prescription_id=? AND id NOT IN ($placeholders)",
            ).use { statement ->
                statement.setObject(1, prescriptionId)
                retainedIds.forEachIndexed { index, id -> statement.setObject(index + 2, id) }
                statement.executeUpdate()
            }
        }
    }

    private fun readRevision(
        connection: java.sql.Connection,
        table: String,
        id: UUID,
        owner: UUID?,
        includeDeleted: Boolean = false,
    ): Long? {
        require(table == "public.prescriptions" || table == "public.purchase_batches")
        val ownerClause = if (owner == null) "" else " AND owner_id=?"
        val sql = if (table == "public.prescriptions") {
            "SELECT revision FROM $table WHERE id=?$ownerClause" +
                (if (includeDeleted) "" else " AND deleted_at IS NULL") + " FOR UPDATE"
        } else {
            """SELECT pb.revision
                 FROM $table pb
                 JOIN public.prescriptions p ON p.id=pb.prescription_id
                WHERE pb.id=?""" +
                (if (includeDeleted) "" else " AND pb.deleted_at IS NULL AND p.deleted_at IS NULL") +
                (if (owner == null) "" else " AND p.owner_id=?") + " FOR UPDATE OF pb"
        }
        return connection.prepareStatement(sql).use { statement ->
            statement.setObject(1, id)
            if (owner != null) statement.setObject(2, owner)
            statement.executeQuery().use { result -> if (result.next()) result.getLong(1) else null }
        }
    }

    private fun checkExpectedRevision(expected: Long, current: Long?) {
        if (current == null) {
            if (expected != 0L) throw RevisionConflict(null)
        } else if (expected != current) {
            throw RevisionConflict(current)
        }
    }

    private fun ownsActivePrescription(connection: java.sql.Connection, owner: UUID, prescriptionId: UUID): Boolean =
        connection.prepareStatement(
            "SELECT 1 FROM public.prescriptions WHERE id=? AND owner_id=? AND deleted_at IS NULL FOR UPDATE",
        ).use { statement ->
            statement.setObject(1, prescriptionId)
            statement.setObject(2, owner)
            statement.executeQuery().use { it.next() }
        }

    private fun recordChange(connection: java.sql.Connection, aggregateType: String, aggregateId: UUID, changeType: String) {
        connection.prepareStatement("SELECT private.record_sync_change(?, ?, ?)").use { statement ->
            statement.setString(1, aggregateType)
            statement.setObject(2, aggregateId)
            statement.setString(3, changeType)
            statement.executeQuery().use { result -> check(result.next()) }
        }
    }

    private fun operationFingerprint(operation: SyncOperationRequest): String = listOf(
        operation.aggregateType.name,
        operation.aggregateId,
        operation.operationType.name,
        operation.expectedRevision?.toString() ?: "null",
        operation.aggregate?.let(::canonicalJson) ?: "null",
    ).joinToString("\n")

    private fun canonicalJson(element: kotlinx.serialization.json.JsonElement): String = when (element) {
        is kotlinx.serialization.json.JsonObject -> element.entries.sortedBy { it.key }.joinToString(",", "{", "}") {
            Json.encodeToString(it.key) + ":" + canonicalJson(it.value)
        }
        is kotlinx.serialization.json.JsonArray -> element.joinToString(",", "[", "]") { canonicalJson(it) }
        else -> element.toString()
    }

    private fun sha256(value: String): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private fun rejected(operation: SyncOperationRequest, code: String, message: String) = SyncOperationResult(
        operationId = operation.operationId,
        aggregateType = operation.aggregateType,
        aggregateId = operation.aggregateId,
        status = SyncOperationStatus.REJECTED,
        errorCode = code,
        message = message,
    )

    private class RevisionConflict(val serverRevision: Long?) : RuntimeException()
}
