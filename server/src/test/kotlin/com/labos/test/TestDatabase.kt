package com.labos.test

import com.labos.Migrations
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager

/**
 * One PostgreSQL container for the whole test run (implementation guide §13.2, "Database").
 *
 * It is prepared exactly like production: the bootstrap script creates the roles, the real
 * migrations run as `labos_owner`, and the application connects as `labos_app`, which owns nothing.
 * Row-level security therefore applies in every test, as it does in production.
 *
 * Tests don't clean up: each creates its own tenants, and row-level security keeps them apart.
 */
object TestDatabase {
    const val APP_USER = "labos_app"
    const val OWNER_USER = "labos_owner"

    private val container: PostgreSQLContainer by lazy {
        val image = DockerImageName.parse(requiredProperty("labos.db.image")).asCompatibleSubstituteFor("postgres")
        PostgreSQLContainer(image).also { postgres ->
            postgres.start()
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                connection.createStatement().use { it.execute(Files.readString(Path.of(requiredProperty("labos.db.bootstrap")))) }
            }
            Migrations.migrate(postgres.jdbcUrl, OWNER_USER, OWNER_USER)
        }
    }

    val jdbcUrl: String get() = container.jdbcUrl

    /** A connection as the application role: what the server itself uses. */
    fun appConnection(): Connection = DriverManager.getConnection(jdbcUrl, APP_USER, APP_USER)

    /** A connection as the owner, for schema checks and for simulating tampering. Bypasses RLS. */
    fun ownerConnection(): Connection = DriverManager.getConnection(jdbcUrl, OWNER_USER, OWNER_USER)

    /** Runs one statement as the owner: how tests set up states the application has no use case for yet. */
    fun executeAsOwner(sql: String) {
        ownerConnection().use { connection -> connection.createStatement().use { it.execute(sql) } }
    }

    private fun requiredProperty(name: String): String =
        System.getProperty(name) ?: error("System property $name is missing; run tests through Gradle")
}

/**
 * Points the application at [TestDatabase], connecting as `labos_app`. Connection details, unlike
 * dynamic properties, are in place however early the data source is created: the embedded server
 * creates it while it starts, before dynamic properties are registered.
 */
@TestConfiguration(proxyBeanMethods = false)
class TestDatabaseConfiguration {
    @Bean
    fun testDatabaseConnection(): JdbcConnectionDetails =
        object : JdbcConnectionDetails {
            override fun getJdbcUrl(): String = TestDatabase.jdbcUrl

            override fun getUsername(): String = TestDatabase.APP_USER

            override fun getPassword(): String = TestDatabase.APP_USER
        }
}
