
package com.imperionite.mdfapi.database

import io.github.cdimascio.dotenv.dotenv
import org.flywaydb.core.Flyway

fun main() {
    val env =
        dotenv {
            directory = "."
            ignoreIfMissing = true
        }

    // TEST_FLYWAY_* takes priority when running integration tests.
    // Existing FLYWAY_* settings remain available for development migrations.
    val flywayUrl = requiredSetting(setting("TEST_FLYWAY_URL", "FLYWAY_URL", env), "TEST_FLYWAY_URL or FLYWAY_URL")
    val flywayUser = requiredSetting(setting("TEST_FLYWAY_USER", "FLYWAY_USER", env), "TEST_FLYWAY_USER or FLYWAY_USER")
    val flywayPassword =
        requiredSetting(
            setting("TEST_FLYWAY_PASSWORD", "FLYWAY_PASSWORD", env),
            "TEST_FLYWAY_PASSWORD or FLYWAY_PASSWORD",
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

    if (flyway.info().current() == null) {
        println("No Flyway history found. Checking whether baseline is required.")
        flyway.baseline()
    }

    val result = flyway.migrate()

    println("MDF database migration completed.")
    println("Migrations executed: ${result.migrationsExecuted}")
}

private fun setting(primaryName: String, fallbackName: String, env: io.github.cdimascio.dotenv.Dotenv): String? =
    System.getenv(primaryName)?.takeIf { it.isNotBlank() }
        ?: env[primaryName]?.takeIf { it.isNotBlank() }
        ?: System.getenv(fallbackName)?.takeIf { it.isNotBlank() }
        ?: env[fallbackName]?.takeIf { it.isNotBlank() }

private fun requiredSetting(value: String?, name: String): String = value?.takeIf { it.isNotBlank() }
    ?: error("Missing required configuration: $name")
