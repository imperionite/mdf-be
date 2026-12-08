package com.imperionite.mdfapi

import io.github.cdimascio.dotenv.dotenv
import io.ktor.server.netty.EngineMain

fun main(args: Array<String>) {
    val env = dotenv {
        directory = "."
        ignoreIfMissing = false
    }

    System.setProperty("DB_JDBC_URL", env["DB_JDBC_URL"])
    System.setProperty("DB_USERNAME", env["DB_USERNAME"])
    System.setProperty("DB_PASSWORD", env["DB_PASSWORD"])

    System.setProperty("FLYWAY_URL", env["FLYWAY_URL"])
    System.setProperty("FLYWAY_USER", env["FLYWAY_USER"])
    System.setProperty("FLYWAY_PASSWORD", env["FLYWAY_PASSWORD"])

    EngineMain.main(args)
}
