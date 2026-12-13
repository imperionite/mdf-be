
package com.imperionite.mdfapi.database

import io.github.cdimascio.dotenv.dotenv
import org.flywaydb.core.Flyway

fun main(args: Array<String>) {
    val migrationPrefix = when {
        args.isEmpty() || args.contentEquals(arrayOf("development")) -> "FLYWAY_"
        args.contentEquals(arrayOf("test")) -> "TEST_FLYWAY_"
        else -> error("Expected no argument, 'development', or 'test' migration environment.")
    }
    val environmentName = if (migrationPrefix == "TEST_FLYWAY_") "INTEGRATION TEST" else "DEVELOPMENT"

    val env =
        dotenv {
            directory = "."
            ignoreIfMissing = true
        }

    // Development and integration-test credentials are selected explicitly.
    // There is deliberately no fallback between FLYWAY_* and TEST_FLYWAY_*.
    val flywayUrl = requiredSetting(setting("${migrationPrefix}URL", env), "${migrationPrefix}URL")
    val flywayUser = requiredSetting(setting("${migrationPrefix}USER", env), "${migrationPrefix}USER")
    val flywayPassword = requiredSetting(setting("${migrationPrefix}PASSWORD", env), "${migrationPrefix}PASSWORD")

    println("Starting MDF database migrations...")
    println("Migration environment: $environmentName")

    migrateDatabase(
        url = flywayUrl,
        user = flywayUser,
        password = flywayPassword,
    )
}

private fun migrateDatabase(url: String, user: String, password: String) {
    val flyway =
        Flyway
            .configure()
            .dataSource(url, user, password)
            .locations("classpath:db/migration")
            .validateMigrationNaming(true)
            .baselineVersion("0")
            .baselineDescription("Existing Supabase database")
            .load()

    val current = flyway.info().current()

    if (current == null) {
        println("No Flyway history found. Checking whether baseline is required.")
        flyway.baseline()
    }

    // Print migration states before execution.
    println("Flyway migration status:")

    flyway.info().all().forEach { migration ->
        println(
            "Version=${migration.version}, " +
                "Description=${migration.description}, " +
                "State=${migration.state}",
        )
    }

    val result = flyway.migrate()

    println("MDF database migration completed.")
    println("Migrations executed: ${result.migrationsExecuted}")
}

/**
 * Resolves a setting from:
 * 1. Process environment variables
 * 2. Project-local .env
 */
private fun setting(name: String, env: io.github.cdimascio.dotenv.Dotenv): String? = System.getenv(name)?.takeIf { it.isNotBlank() }
    ?: env[name]?.takeIf { it.isNotBlank() }

private fun requiredSetting(value: String?, name: String): String = value?.takeIf { it.isNotBlank() }
    ?: error("Missing required configuration: $name")
