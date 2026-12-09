package com.imperionite.mdfapi.routes

import com.imperionite.mdfapi.auth.AuthenticatedUser
import com.imperionite.mdfapi.models.MeResponse
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route

fun Route.authRoutes() {
    authenticate("supabase") {
        route("/api/v1/auth") {
            get("/me") {
                val user = call.principal<AuthenticatedUser>()!!
                call.respond(MeResponse(user.id.toString(), user.email))
            }
        }
    }
}
