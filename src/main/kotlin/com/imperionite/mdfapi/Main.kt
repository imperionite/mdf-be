package com.imperionite.mdfapi

import io.github.cdimascio.dotenv.dotenv
import io.ktor.server.netty.EngineMain

fun main(args: Array<String>) {
    val env =
        dotenv {
            directory = "."
            ignoreIfMissing = false
        }
    listOf(
        "DB_JDBC_URL",
        "DB_USERNAME",
        "DB_PASSWORD",
        "FLYWAY_URL",
        "FLYWAY_USER",
        "FLYWAY_PASSWORD",
        "SUPABASE_URL",
        "SUPABASE_ANON_KEY",
    ).forEach { key -> env[key]?.let { System.setProperty(key, it) } }
    EngineMain.main(args)
}
