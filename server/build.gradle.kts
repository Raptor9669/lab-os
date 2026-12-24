import labos.build.JooqCodegenTask
import org.springframework.boot.gradle.tasks.run.BootRun

plugins {
    id("labos.spring-boot-conventions")
}

description = "Lab OS server: the modular monolith (plan §6, implementation guide §5)"

dependencies {
    implementation(project(":contracts"))
    // The Lab Connect protocol, shared with the agent (ADR-042).
    implementation(project(":libs:connect-protocol"))

    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.jooq)
    implementation(libs.spring.boot.starter.security)
    implementation(libs.spring.boot.starter.oauth2.client)
    implementation(libs.spring.boot.starter.session.jdbc)
    implementation(libs.spring.boot.starter.actuator)
    // Public patient pages are rendered on the server (guide §9.1, ADR-013).
    implementation(libs.spring.boot.starter.thymeleaf)
    // The Lab Connect channel (implementation guide §11.2), and the device CA's certificates.
    implementation(libs.spring.boot.starter.websocket)
    implementation(libs.bouncycastle.pkix)
    implementation(libs.tink)
    implementation(libs.spring.modulith.starter.core)
    implementation(libs.spring.modulith.starter.jdbc)
    // The publication registry, for the job that retries unfinished event deliveries, and the
    // event serializer, which a test checks every event survives.
    implementation(libs.spring.modulith.events.core)
    implementation(libs.jackson.module.kotlin)
    // The plan catalogue (src/main/resources/saas/plans.yaml).
    implementation(libs.jackson.dataformat.yaml)
    // Catalogue imports: the base catalogue and each lab's test list are CSV (guide §22.9).
    implementation(libs.jackson.dataformat.csv)
    implementation(libs.db.scheduler)
    implementation(libs.java.uuid.generator)
    implementation(libs.icu4j)
    implementation(libs.json.canonicalization)
    // Rate limits on patient pages (guide §8.7), counted in a bounded cache.
    implementation(libs.bucket4j)
    implementation(libs.caffeine)
    // QR codes for patient links (ADR-031), and later for report verification (guide §10.6).
    implementation(libs.qrcodegen)
    // Signing reports (implementation guide §10.4, ADR-007): EU DSS prepares, embeds and timestamps
    // PAdES signatures through PDFBox; the signatory's key never leaves their token.
    implementation(platform(libs.dss.bom))
    implementation(libs.dss.pades.pdfbox)
    implementation(libs.dss.service)
    implementation(libs.dss.utils.apache.commons)
    implementation(libs.dss.crl.parser.x509crl)
    implementation(libs.dss.cms.`object`)
    // Flyway runs only in the one-off migration task (Migrations.kt), never inside the application.
    // Email by Amazon SES (implementation guide §12.4), over the JDK's own HTTP client, not Netty's or Apache's.
    implementation(platform(libs.awssdk.bom))
    implementation(libs.awssdk.sesv2) {
        exclude(group = "software.amazon.awssdk", module = "netty-nio-client")
        exclude(group = "software.amazon.awssdk", module = "apache-client")
    }
    implementation(libs.awssdk.url.connection.client)
    implementation(libs.flyway.core)
    implementation(libs.flyway.postgresql)
    implementation(libs.logstash.logback.encoder)
    runtimeOnly(libs.postgresql)

    testImplementation(project(":libs:testkit"))
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.boot.starter.webmvc.test)
    testImplementation(libs.spring.boot.starter.security.test)
    testImplementation(libs.spring.boot.testcontainers)
    testImplementation(libs.spring.modulith.starter.test)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit)
    testImplementation(libs.springmockk)
    // Golden tests read rendered reports' text and page images (com.labos.test.golden).
    testImplementation(libs.pdfbox)
    // Signing tests validate signed reports as a relying party would (PAdES-B-LTA, ADR-048).
    testImplementation(libs.dss.validation)
    testImplementation(libs.dss.policy.jaxb)
    testImplementation(libs.archunit)
}

val migrationsDir = layout.projectDirectory.dir("src/main/resources/db/migration")
val bootstrapSql = rootProject.layout.projectDirectory.file("tools/dev/postgres/bootstrap.sql")
val postgresImageName = libs.versions.postgres.image

// One schema per module (implementation guide §6.1). A module's migrations live in a folder named
// after it, and its jOOQ classes go into its own internal package. `framework` holds Flyway,
// Spring Modulith, db-scheduler and Spring Session tables, which no module reads through jOOQ.
val moduleSchemas: Map<String, String> =
    migrationsDir.asFile
        .listFiles()
        .orEmpty()
        .filter { it.isDirectory && it.name != "framework" }
        .associate { it.name to "com.labos.${it.name}.internal.db.jooq" }

val jooqCodegen =
    tasks.register<JooqCodegenTask>("jooqCodegen") {
        description = "Generates jOOQ classes from the Flyway migrations, one package per module schema."
        group = "build"
        migrations.set(migrationsDir)
        bootstrapScript.set(bootstrapSql)
        postgresImage.set(postgresImageName)
        historySchema.set("framework")
        schemaPackages.set(moduleSchemas)
        viewsPackage.set("com.labos.analytics.internal.db.views")
        outputDirectory.set(layout.buildDirectory.dir("generated/jooq"))
    }

sourceSets {
    main {
        java.srcDir(jooqCodegen)
    }
}

val contractsDir = rootProject.layout.projectDirectory.dir("contracts/openapi")
val keycloakRealm = rootProject.layout.projectDirectory.file("infra/keycloak/staff-realm.json")
val gotenbergImage = rootProject.layout.projectDirectory.dir("infra/gotenberg")
val goldenBaselines = layout.projectDirectory.dir("src/test/resources/reports/golden")

tasks.test {
    systemProperty("labos.db.bootstrap", bootstrapSql.asFile.absolutePath)
    // The contract test compares each operation's x-permission with its controller's @Requires.
    systemProperty("labos.contracts.dir", contractsDir.asFile.absolutePath)
    inputs.dir(contractsDir).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("labos.db.image", postgresImageName.get())
    inputs.file(bootstrapSql).withPathSensitivity(PathSensitivity.RELATIVE)
    // KeycloakStaffDirectoryTest runs the directory against the realm developers use.
    systemProperty("labos.keycloak.image", libs.versions.keycloak.image.get())
    systemProperty("labos.mailpit.image", libs.versions.mailpit.image.get())
    systemProperty("labos.keycloak.realm", keycloakRealm.asFile.absolutePath)
    inputs.file(keycloakRealm).withPathSensitivity(PathSensitivity.RELATIVE)
    // Golden tests render through our Gotenberg image and compare with the approved baselines,
    // which -Plabos.golden.approve rewrites in place for review (infra/gotenberg/README.md).
    systemProperty("labos.gotenberg.dir", gotenbergImage.asFile.absolutePath)
    inputs.dir(gotenbergImage).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("labos.golden.baselines", goldenBaselines.asFile.absolutePath)
    systemProperty("labos.golden.output", layout.buildDirectory.dir("golden").get().asFile.absolutePath)
    val approveGolden = providers.gradleProperty("labos.golden.approve").isPresent
    systemProperty("labos.golden.approve", approveGolden)
    if (approveGolden) outputs.upToDateWhen { false }
    maxHeapSize = "2g"
}

springBoot {
    // Migrations has a main too (it runs as the release step), so name the application explicitly.
    mainClass.set("com.labos.LabOsApplicationKt")
}

// The India base catalogue and its licence notices ship inside the server (guide §22.9).
tasks.processResources {
    from(rootProject.layout.projectDirectory.dir("catalog/base")) {
        into("catalog/base")
        include("*.csv", "NOTICE.md")
    }
    // The state rule-packs, read and checked when the server starts (guide §5.7, ADR-045).
    from(rootProject.layout.projectDirectory.dir("rulepacks")) {
        into("rulepacks")
        include("*/*.yaml")
    }
    // The notice templates' README is for whoever adds a template, not for the server.
    exclude("consent/notices/README.md")
}

tasks.bootJar {
    archiveFileName.set("labos-server.jar")
}

// Local development (implementation guide §4). The `dev` source set holds tools for a developer's
// machine, such as the demo tenant. Like the tests, it sees the server's internals and uses
// libs/testkit's synthetic people; unlike the server, it never goes into the jar.
val dev: SourceSet = sourceSets.create("dev")
kotlin.target.compilations.named("dev") { associateWith(kotlin.target.compilations.getByName("main")) }
configurations.named("devImplementation") { extendsFrom(configurations.implementation.get()) }
configurations.named("devRuntimeOnly") { extendsFrom(configurations.runtimeOnly.get()) }
dependencies { "devImplementation"(project(":libs:testkit")) }
// The same lint rules as the server's own code, in the detekt run that `check` makes.
detekt { source.from("src/dev/kotlin") }
// Nothing else in `check` compiles it, so a change to the server could break `./dev up` unseen.
tasks.named("check") { dependsOn(dev.classesTaskName) }

/** The local database from `./dev up`, with the roles tools/dev/postgres/bootstrap.sql creates. */
val localDatabasePort = providers.environmentVariable("LABOS_DB_PORT").orElse("15432")
val localDatabase =
    mapOf(
        "LABOS_DB_URL" to localDatabasePort.map { "jdbc:postgresql://localhost:$it/labos" }.get(),
        "LABOS_DB_OWNER_USER" to "labos_owner",
        "LABOS_DB_OWNER_PASSWORD" to "labos_owner",
    )

tasks.register<JavaExec>("migrateLocalDatabase") {
    description = "Applies the migrations to the local database that ./dev up starts."
    group = "development"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("com.labos.Migrations")
    environment(localDatabase)
}

tasks.register<JavaExec>("checkLocalRestore") {
    description = "Runs the restore check (ADR-097) against the local database, as a drill runs it against a restored one."
    group = "development"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("com.labos.RestoreCheck")
    workingDir = rootDir
    environment("SPRING_PROFILES_ACTIVE", "dev")
    // A drill's declared failure, such as -PfailedAt=2027-03-01T05:30:00Z, to measure the data lost.
    providers.gradleProperty("failedAt").orNull?.let { args("--labos.platform.restore-check.failed-at=$it") }
}

tasks.register<JavaExec>("loadDemoTenant") {
    description = "Loads the demo tenant into the local database, unless it is there already."
    group = "development"
    classpath = dev.runtimeClasspath
    mainClass.set("com.labos.dev.DemoTenantKt")
    // application-dev.yaml's paths, and the Keycloak realm the demo staff come from, start here.
    workingDir = rootDir
    // `./dev up` asks for both at once, and Gradle would run them side by side on an empty database.
    mustRunAfter("migrateLocalDatabase")
}

tasks.named<BootRun>("bootRun") {
    workingDir = rootDir
    // The dev profile unless told otherwise, against the containers from ./dev up.
    environment("SPRING_PROFILES_ACTIVE", "dev")
}
