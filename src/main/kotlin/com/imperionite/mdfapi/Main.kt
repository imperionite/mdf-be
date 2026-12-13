package com.imperionite.mdfapi

import io.github.cdimascio.dotenv.dotenv
import io.ktor.server.netty.EngineMain

fun main(args: Array<String>) {
    val env =
        dotenv {
            directory = "."
            ignoreIfMissing = true
        }

    listOf(
        "DB_JDBC_URL",
        "DB_USERNAME",
        "DB_PASSWORD",
        "SUPABASE_URL",
        "SUPABASE_ANON_KEY",
        "SUPABASE_JWT_ISSUER",
        "SUPABASE_JWKS_URL",
    ).forEach { key ->
        val environmentValue = System.getenv(key)
        val systemProperty = System.getProperty(key)

        if (environmentValue.isNullOrBlank() && systemProperty.isNullOrBlank()) {
            env[key]?.takeIf { it.isNotBlank() }?.let {
                System.setProperty(key, it)
            }
        }
    }

    EngineMain.main(args)
}
