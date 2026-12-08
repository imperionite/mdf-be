package com.imperionite.mdfapi.plugins

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respondText

fun Application.configureStatusPages() {
    install(StatusPages) {
        exception<Throwable> { call, cause ->
            this@configureStatusPages.environment.log.error("Unhandled server error", cause)

            call.respondText(
                text = "Internal Server Error",
                status = HttpStatusCode.InternalServerError
            )
        }
    }
}
