package org.golfcoder.database

import io.ktor.http.*
import io.r2dbc.pool.ConnectionPool
import io.r2dbc.pool.ConnectionPoolConfiguration
import io.r2dbc.spi.ConnectionFactories
import io.r2dbc.spi.ConnectionFactoryOptions
import org.golfcoder.database.pgpayloads.ExpectedOutputTable
import org.golfcoder.database.pgpayloads.LeaderboardPositionTable
import org.golfcoder.database.pgpayloads.SolutionTable
import org.golfcoder.database.pgpayloads.UserTable
import org.jetbrains.exposed.v1.migration.r2dbc.MigrationUtils
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabaseConfig
import org.jetbrains.exposed.v1.r2dbc.R2dbcTransaction
import org.jetbrains.exposed.v1.r2dbc.transactions.suspendTransaction
import java.time.Duration

suspend fun connectToPostgres(): R2dbcDatabase {
    // DATABASE_URL=postgresql://[user]:[password]@[url]:[port]/[dbname]
    val databaseUrl = System.getenv("DATABASE_URL") ?: "postgresql://postgres@localhost:5432/golfcoder"
    val url = Url(databaseUrl)

    val databaseConfig = R2dbcDatabaseConfig.Builder().apply {
        setUrl("r2dbc:postgresql://${url.host}:${url.port}${url.encodedPath}")
        connectionFactoryOptions {
            option(ConnectionFactoryOptions.DRIVER, "postgresql")
            option(ConnectionFactoryOptions.USER, url.user!!)
            url.password?.takeUnless { it.isEmpty() }?.let { option(ConnectionFactoryOptions.PASSWORD, it) }
            if (url.parameters["ssl"] == "true") {
                option(ConnectionFactoryOptions.SSL, true)
            }
        }
    }

    // Reuse connections, as each new connection leaks a UDP socket from the DNS lookup of the database host.
    val connectionPool = ConnectionPool(
        ConnectionPoolConfiguration.builder(ConnectionFactories.get(databaseConfig.connectionFactoryOptions))
            .initialSize(2)
            .maxSize(10)
            .maxIdleTime(Duration.ofMinutes(30))
            .validationQuery("SELECT 1")
            .build()
    )

    return R2dbcDatabase.connect(connectionPool, databaseConfig).apply {
        suspendTransaction {
            migrateDb()
        }
    }
}

suspend fun testPostgresConnection() = suspendTransaction {
    exec("SELECT 1")
}

// We directly migrate everything without flyway for simplicity.
// This means that in case of errors during migration a manual intervention is required.
suspend fun R2dbcTransaction.migrateDb() {
    val tables = arrayOf(
        UserTable,
        ExpectedOutputTable,
        SolutionTable,
        LeaderboardPositionTable,
    )

    val statements = MigrationUtils.statementsRequiredForDatabaseMigration(*tables)

    if (statements.isEmpty()) {
        println("No database migrations required")
    } else {
        println("Applying database migrations:\n${statements.joinToString("\n")}")
        statements.forEach {
            exec(it)
        }
    }
}