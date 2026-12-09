package com.imperionite.mdfapi.database

import io.github.cdimascio.dotenv.dotenv
import org.flywaydb.core.Flyway

fun main() {
    val env =
        dotenv {
            directory = "."
            ignoreIfMissing = false
        }

    val flywayUrl = requiredSetting(env["FLYWAY_URL"], "FLYWAY_URL")
    val flywayUser = requiredSetting(env["FLYWAY_USER"], "FLYWAY_USER")
    val flywayPassword =
        requiredSetting(
            env["FLYWAY_PASSWORD"],
            "FLYWAY_PASSWORD",
        )

    println("Starting MDF database migrations...")

    val flyway =
        Flyway
            .configure()
            .dataSource(flywayUrl, flywayUser, flywayPassword)
            .locations("classpath:db/migration")
            .validateMigrationNaming(true)
            .baselineVersion("0")
            .baselineDescription("Existing Supabase database")
            .load()

    // Record the existing database as the starting point
    // only when Flyway has no schema history table.
    if (flyway.info().current() == null) {
        println("No Flyway history found. Checking whether baseline is required.")

        flyway.baseline()
    }

    val result = flyway.migrate()

    println("MDF database migration completed.")
    println("Migrations executed: ${result.migrationsExecuted}")
}

private fun requiredSetting(value: String?, name: String): String = value?.takeIf { it.isNotBlank() }
    ?: error("Missing required .env setting: $name")
