package labos.build

import org.flywaydb.core.Flyway
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.jooq.codegen.GenerationTool
import org.jooq.meta.jaxb.Configuration
import org.jooq.meta.jaxb.Database
import org.jooq.meta.jaxb.Generate
import org.jooq.meta.jaxb.Generator
import org.jooq.meta.jaxb.Logging
import org.jooq.meta.jaxb.MatcherRule
import org.jooq.meta.jaxb.MatcherTransformType
import org.jooq.meta.jaxb.Matchers
import org.jooq.meta.jaxb.MatchersSchemaType
import org.jooq.meta.jaxb.Strategy
import org.jooq.meta.jaxb.Target
import org.postgresql.ds.PGSimpleDataSource
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import java.sql.Connection
import javax.sql.DataSource

/**
 * Generates jOOQ classes from the real Flyway migrations (implementation guide §6.1).
 *
 * The task starts a throwaway PostgreSQL container, runs the bootstrap script that creates the
 * database roles, applies every migration as `labos_owner`, then generates one package per
 * schema. Each package lives in its module's `internal.db` package, so Spring Modulith stops other
 * modules from using another module's tables.
 */
@CacheableTask
abstract class JooqCodegenTask : DefaultTask() {
    /** The Flyway migrations, `server/src/main/resources/db/migration`. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val migrations: DirectoryProperty

    /** The script that creates the database roles, shared with local development and tests. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val bootstrapScript: RegularFileProperty

    @get:Input
    abstract val postgresImage: Property<String>

    /** The schema that holds Flyway's history table. */
    @get:Input
    abstract val historySchema: Property<String>

    /** Each schema to generate, mapped to the package its classes go into. */
    @get:Input
    abstract val schemaPackages: MapProperty<String, String>

    /**
     * The package each schema's reporting views (`rpt_*`) go into instead, in a subpackage named
     * after the schema: the reading module's, so the owning module never reads them (guide §6.1).
     */
    @get:Input
    abstract val viewsPackage: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val output = outputDirectory.get().asFile
        output.deleteRecursively()
        output.mkdirs()

        PostgreSQLContainer(DockerImageName.parse(postgresImage.get()).asCompatibleSubstituteFor("postgres")).use { postgres ->
            postgres.start()
            // Data sources from the driver itself: DriverManager can't see drivers loaded by a
            // Gradle plugin's classloader.
            dataSource(postgres.jdbcUrl, postgres.username, postgres.password).connection.use { connection ->
                connection.createStatement().use { it.execute(bootstrapScript.get().asFile.readText()) }
            }
            val owner = dataSource(postgres.jdbcUrl, OWNER_ROLE, OWNER_ROLE)
            Flyway
                .configure(javaClass.classLoader)
                .dataSource(owner)
                .locations("filesystem:${migrations.get().asFile.absolutePath}")
                .defaultSchema(historySchema.get())
                .createSchemas(true)
                .failOnMissingLocations(true)
                .load()
                .migrate()

            owner.connection.use { connection ->
                schemaPackages.get().toSortedMap().forEach { (schema, packageName) ->
                    val tables = Objects(includes = ".*", excludes = "flyway_schema_history|$VIEWS")
                    GenerationTool().apply { setConnection(connection) }.run(configuration(schema, packageName, tables, output.absolutePath))
                    if (hasViews(connection, schema)) {
                        val views = Objects(includes = VIEWS, excludes = "")
                        val viewsPackageName = "${viewsPackage.get()}.$schema"
                        GenerationTool().apply { setConnection(connection) }.run(configuration(schema, viewsPackageName, views, output.absolutePath))
                    }
                }
            }
        }
    }

    private fun dataSource(
        url: String,
        user: String,
        password: String,
    ): DataSource =
        PGSimpleDataSource().apply {
            setUrl(url)
            this.user = user
            this.password = password
        }

    /** Whether [schema] has any reporting view. */
    private fun hasViews(
        connection: Connection,
        schema: String,
    ): Boolean =
        connection.prepareStatement("select exists (select 1 from pg_views where schemaname = ? and viewname ~ ?)").use { statement ->
            statement.setString(1, schema)
            statement.setString(2, "^$VIEWS$")
            statement.executeQuery().use { it.next() && it.getBoolean(1) }
        }

    /** The objects of a schema one generation includes and excludes, as jOOQ's regular expressions. */
    private data class Objects(
        val includes: String,
        val excludes: String,
    )

    private fun configuration(
        schema: String,
        packageName: String,
        objects: Objects,
        directory: String,
    ): Configuration =
        Configuration()
            .withLogging(Logging.WARN)
            .withGenerator(
                Generator()
                    .withName("org.jooq.codegen.JavaGenerator")
                    .withStrategy(schemaClassNames())
                    .withDatabase(
                        Database()
                            .withName("org.jooq.meta.postgres.PostgresDatabase")
                            .withInputSchema(schema)
                            .withOutputSchemaToDefault(false)
                            .withIncludes(objects.includes)
                            .withExcludes(objects.excludes),
                    ).withGenerate(
                        Generate()
                            .withRecords(true)
                            .withPojos(false)
                            .withDaos(false)
                            .withJavaTimeTypes(true)
                            .withGeneratedAnnotation(false)
                            .withNullableAnnotation(true)
                            .withNullableAnnotationType("org.jspecify.annotations.Nullable")
                            .withNonnullAnnotation(true)
                            .withNonnullAnnotationType("org.jspecify.annotations.NonNull")
                            .withRoutines(false)
                            .withSequences(false),
                    ).withTarget(
                        Target()
                            .withPackageName(packageName)
                            .withDirectory(directory)
                            .withClean(true),
                    ),
            )

    /**
     * Names each schema's class `<Schema>Schema`, so that a module named like a jOOQ type (the
     * catalog module's `Catalog`, say) doesn't clash with it in the generated code.
     */
    private fun schemaClassNames(): Strategy =
        Strategy().withMatchers(
            Matchers().withSchemas(
                MatchersSchemaType().withSchemaClass(
                    MatcherRule().withTransform(MatcherTransformType.PASCAL).withExpression("$0_schema"),
                ),
            ),
        )

    private companion object {
        /** Created by the bootstrap script; its password equals its name outside production. */
        const val OWNER_ROLE = "labos_owner"

        /** Reporting views, which only the module that reads them sees (guide §6.1, ADR-086). */
        const val VIEWS = "rpt_.*"
    }
}
