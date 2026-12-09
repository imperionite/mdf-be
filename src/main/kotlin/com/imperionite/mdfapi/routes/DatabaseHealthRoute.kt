package com.imperionite.mdfapi.routes

import com.imperionite.mdfapi.database.DatabaseFactory
import com.zaxxer.hikari.HikariDataSource
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.log
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

fun Route.databaseHealthRoute(dataSource: HikariDataSource) {
    get("/health/database") {
        try {
            val healthy = DatabaseFactory.checkConnection(dataSource)

            if (healthy) {
                call.respond(
                    HttpStatusCode.OK,
                    mapOf(
                        "status" to "ok",
                        "database" to "connected",
                    ),
                )
            } else {
                call.respond(
                    HttpStatusCode.ServiceUnavailable,
                    mapOf(
                        "status" to "unavailable",
                        "database" to "disconnected",
                    ),
                )
            }
        } catch (exception: Exception) {
            call.application.log.error(
                "Database health check failed.",
                exception,
            )

            call.respond(
                HttpStatusCode.ServiceUnavailable,
                mapOf(
                    "status" to "unavailable",
                    "database" to "disconnected",
                ),
            )
        }
    }
}
