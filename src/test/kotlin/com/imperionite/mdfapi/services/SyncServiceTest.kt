package com.imperionite.mdfapi.services

import com.imperionite.mdfapi.database.AccountTransaction
import com.imperionite.mdfapi.models.SyncAggregateType
import com.imperionite.mdfapi.models.SyncOperationRequest
import com.imperionite.mdfapi.models.SyncOperationType
import com.imperionite.mdfapi.repositories.SyncRepository
import com.zaxxer.hikari.HikariDataSource
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertFailsWith

class SyncServiceTest {
    private fun service(dataSource: HikariDataSource) = SyncService(
        SyncRepository(AccountTransaction(dataSource)),
    )

    private fun unusedDataSource() = HikariDataSource().apply {
        jdbcUrl = "jdbc:postgresql://127.0.0.1:1/not-used"
        username = "not-used"
        password = "not-used"
    }

    @Test
    fun `push rejects batches larger than fifty before database access`() {
        val dataSource = unusedDataSource()

        try {
            val operations = List(51) {
                SyncOperationRequest(
                    operationId = UUID.randomUUID().toString(),
                    aggregateType = SyncAggregateType.PRESCRIPTION,
                    aggregateId = UUID.randomUUID().toString(),
                    operationType = SyncOperationType.UPSERT,
                    expectedRevision = 0,
                )
            }

            assertFailsWith<IllegalArgumentException> {
                service(dataSource).push(UUID.randomUUID(), operations)
            }
        } finally {
            dataSource.close()
        }
    }

    @Test
    fun `pull rejects page size above five hundred before database access`() {
        val dataSource = unusedDataSource()

        try {
            assertFailsWith<IllegalArgumentException> {
                service(dataSource).pull(UUID.randomUUID(), 0, 501)
            }
        } finally {
            dataSource.close()
        }
    }
}
