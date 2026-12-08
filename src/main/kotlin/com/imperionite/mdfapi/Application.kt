
package com.imperionite.mdfapi

import com.imperionite.mdfapi.database.DatabaseFactory
import com.imperionite.mdfapi.plugins.configureHttp
import com.imperionite.mdfapi.plugins.configureSerialization
import com.imperionite.mdfapi.plugins.configureStatusPages
import com.imperionite.mdfapi.routes.configureRouting
import com.imperionite.mdfapi.routes.databaseHealthRoute
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.log
import io.ktor.server.routing.routing

// Shared initialization for production and tests.
fun Application.configureCore() {
    configureStatusPages()
    configureHttp()
    configureSerialization()
    configureRouting()
}

// Production application initialization.
fun Application.rootModule() {
    configureCore()

    val dataSource = DatabaseFactory.createDataSource(environment.config)

    try {
        val databaseInfo = DatabaseFactory.verifyConnection(dataSource)

        log.info(
            "Connected to PostgreSQL database '{}' as role '{}'",
            databaseInfo.databaseName,
            databaseInfo.username
        )
    } catch (exception: Exception) {
        dataSource.close()
        log.error("Failed to connect to PostgreSQL.", exception)
        throw exception
    }

    monitor.subscribe(ApplicationStopped) {
        dataSource.close()
        log.info("PostgreSQL connection pool closed.")
    }

    routing {
        databaseHealthRoute(dataSource)
    }
}
