package com.imperionite.mdfapi.database

import com.zaxxer.hikari.HikariDataSource
import java.sql.Connection
import java.util.UUID

class AccountTransaction(private val dataSource: HikariDataSource) {
    fun <T> run(accountId: UUID, block: (Connection) -> T): T = dataSource.connection.use { connection ->
        connection.autoCommit = false
        try {
            connection.prepareStatement("SELECT set_config('app.current_user_id', ?, true)").use {
                it.setString(1, accountId.toString())
                it.execute()
            }
            val result = block(connection)
            connection.commit()
            result
        } catch (error: Throwable) {
            connection.rollback()
            throw error
        } finally {
            connection.autoCommit = true
        }
    }
}
