package com.labos

import org.flywaydb.core.Flyway
import org.flywaydb.core.api.output.MigrateResult
import kotlin.system.exitProcess

/**
 * Runs the database migrations (implementation guide §6.1).
 *
 * Migrations run as `labos_owner` in a one-off task before each deployment; the application itself
 * connects as `labos_app` and never runs them. The server image runs this class with:
 *
 * ```
 * java -cp labos-server.jar -Dloader.main=com.labos.Migrations org.springframework.boot.loader.launch.PropertiesLauncher
 * ```
 *
 * Tests and local development call [migrate] directly, so every environment applies migrations
 * the same way.
 */
object Migrations {
    /** The schema that holds Flyway's history, next to the other framework tables. */
    const val HISTORY_SCHEMA = "framework"

    fun migrate(
        jdbcUrl: String,
        ownerUser: String,
        ownerPassword: String,
    ): MigrateResult =
        Flyway
            .configure()
            .dataSource(jdbcUrl, ownerUser, ownerPassword)
            .locations("classpath:db/migration")
            .defaultSchema(HISTORY_SCHEMA)
            .createSchemas(true)
            .validateMigrationNaming(true)
            .failOnMissingLocations(true)
            .load()
            .migrate()

    @JvmStatic
    fun main(args: Array<String>) {
        val result =
            migrate(
                jdbcUrl = requiredEnv("LABOS_DB_URL"),
                ownerUser = requiredEnv("LABOS_DB_OWNER_USER"),
                ownerPassword = requiredEnv("LABOS_DB_OWNER_PASSWORD"),
            )
        println("Applied ${result.migrationsExecuted} migration(s); schema version ${result.targetSchemaVersion ?: "unchanged"}")
        exitProcess(if (result.success) 0 else 1)
    }

    private fun requiredEnv(name: String): String =
        System.getenv(name)?.takeIf { it.isNotBlank() } ?: error("Environment variable $name is required")
}
