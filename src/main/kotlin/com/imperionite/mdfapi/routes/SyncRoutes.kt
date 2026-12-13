package com.imperionite.mdfapi.routes

import com.imperionite.mdfapi.auth.AuthenticatedUser
import com.imperionite.mdfapi.models.SyncLimits
import com.imperionite.mdfapi.models.SyncPushRequest
import com.imperionite.mdfapi.services.SyncOperations
import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route

fun Route.syncRoutes(service: SyncOperations) {
    authenticate("supabase") {
        route("/api/v1/sync") {
            get("/pull") {
                val user = call.principal<AuthenticatedUser>()!!
                val afterChangeIdParameter = call.request.queryParameters["afterChangeId"]
                val afterChangeId = afterChangeIdParameter?.toLongOrNull() ?: if (afterChangeIdParameter == null) 0L else -1L
                val pageSizeParameter = call.request.queryParameters["pageSize"]
                val pageSize = pageSizeParameter?.toIntOrNull()
                    ?: if (pageSizeParameter == null) SyncLimits.DEFAULT_PULL_PAGE_SIZE else 0

                if (afterChangeId < 0) {
                    call.respond(
                        HttpStatusCode.BadRequest,
                        mapOf("error" to "BAD_REQUEST", "message" to "afterChangeId must be zero or greater."),
                    )
                    return@get
                }
                if (pageSize !in 1..SyncLimits.MAX_PULL_PAGE_SIZE) {
                    call.respond(
                        HttpStatusCode.BadRequest,
                        mapOf("error" to "BAD_REQUEST", "message" to "pageSize must be between 1 and ${SyncLimits.MAX_PULL_PAGE_SIZE}."),
                    )
                    return@get
                }

                call.respond(service.pull(user.id, afterChangeId, pageSize))
            }

            post("/push") {
                val user = call.principal<AuthenticatedUser>()!!
                val request = call.receive<SyncPushRequest>()
                call.respond(service.push(user.id, request.operations))
            }
        }
    }
}
