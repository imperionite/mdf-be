package com.imperionite.mdfapi

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.github.cdimascio.dotenv.dotenv
import java.util.UUID

internal object DatabaseTestSupport {
    private val env =
        dotenv {
            directory = "."
            ignoreIfMissing = true
        }

    val userA: UUID by lazy { UUID.fromString(requiredSetting("TEST_USER_A_ID")) }
    val userB: UUID by lazy { UUID.fromString(requiredSetting("TEST_USER_B_ID")) }

    val appDataSource: HikariDataSource by lazy {
        createDataSource(
            jdbcUrl = requiredSetting("TEST_DB_JDBC_URL"),
            username = requiredSetting("TEST_DB_USERNAME"),
            password = requiredSetting("TEST_DB_PASSWORD"),
            poolName = "MDF-Integration-Test-App",
        )
    }

    private val adminDataSource: HikariDataSource by lazy {
        createDataSource(
            jdbcUrl = requiredSetting("TEST_FLYWAY_URL"),
            username = requiredSetting("TEST_FLYWAY_USER"),
            password = requiredSetting("TEST_FLYWAY_PASSWORD"),
            poolName = "MDF-Integration-Test-Admin",
        )
    }

    fun verifyConfiguration() {
        require(userA != userB) {
            "TEST_USER_A_ID and TEST_USER_B_ID must be different users."
        }

        adminDataSource.connection.use { connection ->
            connection.prepareStatement(
                "SELECT COUNT(*) FROM auth.users WHERE id IN (?, ?)",
            ).use { statement ->
                statement.setObject(1, userA)
                statement.setObject(2, userB)

                statement.executeQuery().use { result ->
                    check(result.next() && result.getInt(1) == 2) {
                        "Both integration-test users must exist in the mdf-test Supabase Auth users table."
                    }
                }
            }
        }

        appDataSource.connection.use { connection ->
            connection.prepareStatement(
                """
                SELECT rolbypassrls
                FROM pg_roles
                WHERE rolname = current_user
                """.trimIndent(),
            ).use { statement ->
                statement.executeQuery().use { result ->
                    check(result.next()) {
                        "Could not identify the application database role."
                    }
                    check(!result.getBoolean("rolbypassrls")) {
                        "The integration-test application role must not have BYPASSRLS."
                    }
                }
            }
        }
    }

    fun currentCursor(ownerId: UUID): Long = adminDataSource.connection.use { connection ->
        connection.prepareStatement(
            "SELECT COALESCE((SELECT last_change_id FROM public.account_sync_state WHERE owner_id=?), 0)",
        ).use { statement ->
            statement.setObject(1, ownerId)
            statement.executeQuery().use { result ->
                result.next()
                result.getLong(1)
            }
        }
    }

    fun deletePrescription(prescriptionId: UUID) {
        adminDataSource.connection.use { connection ->
            connection.autoCommit = false
            try {
                val aggregateIds = mutableListOf(prescriptionId)
                connection.prepareStatement(
                    "SELECT id FROM public.purchase_batches WHERE prescription_id=?",
                ).use { statement ->
                    statement.setObject(1, prescriptionId)
                    statement.executeQuery().use { result ->
                        while (result.next()) aggregateIds += result.getObject(1, UUID::class.java)
                    }
                }
                aggregateIds.forEach { aggregateId ->
                    connection.prepareStatement("DELETE FROM public.sync_operations WHERE aggregate_id=?").use { statement ->
                        statement.setObject(1, aggregateId)
                        statement.executeUpdate()
                    }
                    connection.prepareStatement("DELETE FROM public.sync_changes WHERE aggregate_id=?").use { statement ->
                        statement.setObject(1, aggregateId)
                        statement.executeUpdate()
                    }
                }
                connection.prepareStatement("DELETE FROM public.purchase_batch_items WHERE prescription_id=?").use { statement ->
                    statement.setObject(1, prescriptionId)
                    statement.executeUpdate()
                }
                connection.prepareStatement("DELETE FROM public.purchase_batches WHERE prescription_id=?").use { statement ->
                    statement.setObject(1, prescriptionId)
                    statement.executeUpdate()
                }
                connection.prepareStatement("DELETE FROM public.prescriptions WHERE id=?").use { statement ->
                    statement.setObject(1, prescriptionId)
                    statement.executeUpdate()
                }
                connection.commit()
            } catch (error: Throwable) {
                connection.rollback()
                throw error
            }
        }
    }

    private fun createDataSource(jdbcUrl: String, username: String, password: String, poolName: String): HikariDataSource {
        val config =
            HikariConfig().apply {
                this.jdbcUrl = jdbcUrl
                this.username = username
                this.password = password
                maximumPoolSize = 3
                minimumIdle = 0
                connectionTimeout = 10_000
                this.poolName = poolName
            }

        return HikariDataSource(config)
    }

    private fun requiredSetting(name: String): String = (
        System.getenv(name)
            ?: env[name]
        )?.takeIf { it.isNotBlank() }
        ?: error("Missing required integration-test setting: $name")
}
