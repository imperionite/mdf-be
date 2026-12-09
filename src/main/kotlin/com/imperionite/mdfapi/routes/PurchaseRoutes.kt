package com.imperionite.mdfapi.routes

import com.imperionite.mdfapi.auth.AuthenticatedUser
import com.imperionite.mdfapi.models.PurchaseBatchRequest
import com.imperionite.mdfapi.services.MdfOperations
import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import java.util.UUID

fun Route.purchaseRoutes(service: MdfOperations) {
    authenticate("supabase") {
        route("/api/v1/prescriptions/{prescriptionId}/purchases") {
            get {
                val user = call.principal<AuthenticatedUser>()!!
                val pid = UUID.fromString(call.parameters["prescriptionId"])
                call.respond(service.listPurchases(user.id, pid))
            }
            post {
                val user = call.principal<AuthenticatedUser>()!!
                val pid = UUID.fromString(call.parameters["prescriptionId"])
                call.respond(HttpStatusCode.Created, service.createPurchase(user.id, pid, call.receive<PurchaseBatchRequest>()))
            }
            delete("/{batchId}") {
                val user = call.principal<AuthenticatedUser>()!!
                val pid = UUID.fromString(call.parameters["prescriptionId"])
                val bid = UUID.fromString(call.parameters["batchId"])
                if (service.deletePurchase(
                        user.id,
                        pid,
                        bid,
                    )
                ) {
                    call.respond(HttpStatusCode.NoContent)
                } else {
                    call.respond(HttpStatusCode.NotFound)
                }
            }
        }
    }
}
