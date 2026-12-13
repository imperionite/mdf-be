package com.imperionite.mdfapi.services

import com.imperionite.mdfapi.models.SyncOperationRequest
import com.imperionite.mdfapi.models.SyncPullResponse
import com.imperionite.mdfapi.models.SyncPushResponse
import java.util.UUID

interface SyncOperations {
    fun push(owner: UUID, operations: List<SyncOperationRequest>): SyncPushResponse

    fun pull(owner: UUID, afterChangeId: Long, pageSize: Int): SyncPullResponse
}
