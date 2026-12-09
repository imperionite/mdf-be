package com.imperionite.mdfapi.routes

import com.imperionite.mdfapi.auth.AuthenticatedUser
import com.imperionite.mdfapi.models.PrescriptionRequest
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
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import java.util.UUID

fun Route.prescriptionRoutes(service: MdfOperations) {
    authenticate("supabase") {
        route("/api/v1/prescriptions") {
            get { call.respond(service.listPrescriptions(call.principal<AuthenticatedUser>()!!.id)) }
            post {
                val user = call.principal<AuthenticatedUser>()!!
                val body = call.receive<PrescriptionRequest>()
                call.respond(HttpStatusCode.Created, service.createPrescription(user.id, body))
            }
            get("/{id}") {
                val user = call.principal<AuthenticatedUser>()!!
                val id = UUID.fromString(call.parameters["id"])
                val result = service.getPrescription(user.id, id)
                if (result == null) call.respond(HttpStatusCode.NotFound) else call.respond(result)
            }
            put("/{id}") {
                val user = call.principal<AuthenticatedUser>()!!
                val id = UUID.fromString(call.parameters["id"])
                val result = service.updatePrescription(user.id, id, call.receive())
                if (result == null) call.respond(HttpStatusCode.NotFound) else call.respond(result)
            }
            delete("/{id}") {
                val user = call.principal<AuthenticatedUser>()!!
                val id = UUID.fromString(call.parameters["id"])
                if (service.deletePrescription(
                        user.id,
                        id,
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
