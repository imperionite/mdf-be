package com.imperionite.mdfapi

import com.imperionite.mdfapi.database.AccountTransaction
import com.imperionite.mdfapi.database.DatabaseFactory
import com.imperionite.mdfapi.plugins.configureAuthentication
import com.imperionite.mdfapi.plugins.configureHttp
import com.imperionite.mdfapi.plugins.configureSerialization
import com.imperionite.mdfapi.plugins.configureStatusPages
import com.imperionite.mdfapi.repositories.MdfRepository
import com.imperionite.mdfapi.repositories.SyncRepository
import com.imperionite.mdfapi.routes.*
import com.imperionite.mdfapi.services.MdfService
import com.imperionite.mdfapi.services.SyncService
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.log
import io.ktor.server.routing.routing

fun Application.configureCore() {
    configureStatusPages()
    configureHttp()
    configureSerialization()
    routing { configureRouting() }
}

fun Application.rootModule() {
    configureStatusPages()
    configureHttp()
    configureSerialization()
    configureAuthentication()

    val dataSource = DatabaseFactory.createDataSource(environment.config)
    try {
        val info = DatabaseFactory.verifyConnection(dataSource)
        log.info("Connected to PostgreSQL database '{}' as role '{}'", info.databaseName, info.username)
    } catch (exception: Exception) {
        dataSource.close()
        log.error("Failed to connect to PostgreSQL.", exception)
        throw exception
    }
    monitor.subscribe(ApplicationStopped) {
        dataSource.close()
        log.info("PostgreSQL connection pool closed.")
    }

    val accountTransaction = AccountTransaction(dataSource)
    val service = MdfService(MdfRepository(accountTransaction))
    val syncRepository = SyncRepository(accountTransaction)
    val syncService = SyncService(syncRepository)
    routing {
        configureRouting()
        databaseHealthRoute(dataSource)
        authRoutes()
        prescriptionRoutes(service)
        purchaseRoutes(service)
        syncRoutes(syncService)
    }
}
