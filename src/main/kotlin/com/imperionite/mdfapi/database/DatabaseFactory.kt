package com.imperionite.mdfapi.database

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.ktor.server.config.ApplicationConfig

object DatabaseFactory {
    fun createDataSource(config: ApplicationConfig): HikariDataSource {
        val hikariConfig =
            HikariConfig().apply {
                jdbcUrl =
                    requiredSetting(
                        config,
                        "mdf.database.jdbcUrl",
                    )

                username =
                    requiredSetting(
                        config,
                        "mdf.database.username",
                    )

                password =
                    requiredSetting(
                        config,
                        "mdf.database.password",
                    )

                maximumPoolSize = config
                    .propertyOrNull("mdf.database.maximumPoolSize")
                    ?.getString()
                    ?.toIntOrNull() ?: 5

                minimumIdle = 1
                connectionTimeout = 10_000
                poolName = "MDF-PostgreSQL-Pool"
            }

        return HikariDataSource(hikariConfig)
    }

    fun verifyConnection(dataSource: HikariDataSource): DatabaseConnectionInfo {
        dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement
                    .executeQuery(
                        "SELECT current_database(), current_user",
                    ).use { result ->
                        check(result.next()) {
                            "Database verification returned no result."
                        }

                        return DatabaseConnectionInfo(
                            databaseName = result.getString(1),
                            username = result.getString(2),
                        )
                    }
            }
        }
    }

    fun checkConnection(dataSource: HikariDataSource): Boolean = dataSource.connection.use { connection ->
        connection.isValid(5)
    }

    private fun requiredSetting(config: ApplicationConfig, key: String): String = config
        .propertyOrNull(key)
        ?.getString()
        ?.takeIf { it.isNotBlank() }
        ?: error("Missing required configuration: $key")
}

data class DatabaseConnectionInfo(val databaseName: String, val username: String)
