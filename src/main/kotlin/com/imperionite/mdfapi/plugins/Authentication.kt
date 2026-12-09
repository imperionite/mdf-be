package com.imperionite.mdfapi.plugins

import com.imperionite.mdfapi.auth.SupabaseTokenVerifier
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.bearer

fun Application.configureAuthentication() {
    val config = environment.config
    val url = config.property("mdf.supabase.url").getString()
    val anonKey = config.property("mdf.supabase.anonKey").getString()
    val issuer =
        config
            .propertyOrNull("mdf.supabase.issuer")
            ?.getString()
            ?.takeIf { it.isNotBlank() } ?: "${url.trimEnd('/')}/auth/v1"
    val jwksUrl =
        config
            .propertyOrNull("mdf.supabase.jwksUrl")
            ?.getString()
            ?.takeIf { it.isNotBlank() } ?: "${url.trimEnd('/')}/auth/v1/.well-known/jwks.json"
    val verifier = SupabaseTokenVerifier(url, anonKey, issuer, jwksUrl)

    install(Authentication) {
        bearer("supabase") {
            authenticate { credential -> verifier.verify(credential.token) }
        }
    }
}
