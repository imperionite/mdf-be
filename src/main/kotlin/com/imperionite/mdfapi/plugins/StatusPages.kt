package com.imperionite.mdfapi.plugins

import com.imperionite.mdfapi.models.ErrorResponse
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.path
import io.ktor.server.response.respond
import kotlinx.serialization.SerializationException
import java.time.DateTimeException

fun Application.configureStatusPages() {
    install(StatusPages) {
        exception<IllegalArgumentException> { call, cause ->
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("BAD_REQUEST", cause.message ?: "Invalid request."))
        }
        exception<SerializationException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("BAD_REQUEST", "The request body contains invalid JSON or fields."))
        }
        exception<DateTimeException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("BAD_REQUEST", "Invalid date value."))
        }
        exception<Throwable> { call, cause ->
            val causedBySerialization = generateSequence(cause) { it.cause }
                .any { it is SerializationException }
            if (causedBySerialization) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("BAD_REQUEST", "The request body contains invalid JSON or fields."))
            } else {
                this@configureStatusPages.environment.log.error("Unhandled server error at ${call.request.path()}", cause)
                call.respond(
                    HttpStatusCode.InternalServerError,
                    ErrorResponse("INTERNAL_SERVER_ERROR", "An unexpected server error occurred."),
                )
            }
        }
    }
}
