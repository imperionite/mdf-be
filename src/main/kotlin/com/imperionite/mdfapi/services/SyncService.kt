package com.imperionite.mdfapi.services

import com.imperionite.mdfapi.models.SyncLimits
import com.imperionite.mdfapi.models.SyncOperationRequest
import com.imperionite.mdfapi.models.SyncPullResponse
import com.imperionite.mdfapi.models.SyncPushResponse
import com.imperionite.mdfapi.repositories.SyncRepository
import java.util.UUID

class SyncService(private val repository: SyncRepository) : SyncOperations {
    override fun push(owner: UUID, operations: List<SyncOperationRequest>): SyncPushResponse {
        require(operations.size in 1..SyncLimits.MAX_PUSH_OPERATIONS) {
            "A push batch must contain between 1 and ${SyncLimits.MAX_PUSH_OPERATIONS} operations."
        }
        return SyncPushResponse(operations.map { operation -> repository.processOperation(owner, operation) })
    }

    override fun pull(owner: UUID, afterChangeId: Long, pageSize: Int): SyncPullResponse {
        require(afterChangeId >= 0) { "afterChangeId must be zero or greater." }
        require(pageSize in 1..SyncLimits.MAX_PULL_PAGE_SIZE) {
            "pageSize must be between 1 and ${SyncLimits.MAX_PULL_PAGE_SIZE}."
        }
        return repository.pull(owner, afterChangeId, pageSize)
    }
}
