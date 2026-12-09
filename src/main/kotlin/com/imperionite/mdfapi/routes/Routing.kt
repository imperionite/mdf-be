package com.imperionite.mdfapi.routes

import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

fun Route.configureRouting() {
    get("/") { call.respondText("MDF API is running.") }
    get("/json/kotlinx-serialization") { call.respond(mapOf("hello" to "world")) }
}
