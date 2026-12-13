// Conventions for every Kotlin project in the repository (implementation guide §3, §5.3).
// ktlint and detekt run in `check`, and their warnings fail the build.

import dev.detekt.gradle.Detekt
import dev.detekt.gradle.extensions.FailOnSeverity
import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jlleitschuh.gradle.ktlint")
    id("dev.detekt")
}

val catalog = the<VersionCatalogsExtension>().named("libs")
fun version(alias: String): String = catalog.findVersion(alias).get().requiredVersion
fun library(alias: String) = catalog.findLibrary(alias).get()

kotlin {
    jvmToolchain(version("java").toInt())
    compilerOptions {
        allWarningsAsErrors.set(true)
        freeCompilerArgs.add("-Xjsr305=strict")
    }
}

dependencies {
    // One BOM for every project, so shared libraries resolve to the same versions everywhere.
    "implementation"(platform(library("spring-boot-bom")))
    "testImplementation"(library("kotest-assertions"))
    "testImplementation"(library("kotest-property"))
    "testImplementation"(library("mockk"))
    "testImplementation"("org.junit.jupiter:junit-jupiter")
    "testRuntimeOnly"(library("junit-platform-launcher"))
}

ktlint {
    version.set(version("ktlint"))
    filter {
        exclude { it.file.path.contains("/build/generated/") }
    }
}

detekt {
    buildUponDefaultConfig.set(true)
    allRules.set(false)
    parallel.set(true)
    failOnSeverity.set(FailOnSeverity.Info)
    config.setFrom(rootProject.files("config/detekt/detekt.yml"))
}

tasks.withType<Detekt>().configureEach {
    jvmTarget.set(version("java"))
    exclude("**/build/generated/**")
    reports {
        html.required.set(true)
        sarif.required.set(true)
        checkstyle.required.set(false)
        markdown.required.set(false)
    }
}

val requirementResults = layout.buildDirectory.dir("test-results/requirements")

// This project's requirement results, for the traceability matrix that tools/validation-report builds.
configurations.consumable("requirementResultsElements") {
    attributes { attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category::class.java, "requirement-results")) }
    outgoing.artifact(requirementResults) { builtBy(tasks.named("test")) }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // Mockito and MockK attach an agent at runtime; say so explicitly instead of relying on the JVM warning.
    jvmArgs("-XX:+EnableDynamicAgentLoading", "-Xshare:off")
    systemProperty("labos.requirements.dir", requirementResults.get().asFile.absolutePath)
    // Runs libs/testkit's log-canary check in every test (guide §8.6), and no other library's extensions.
    systemProperty("junit.jupiter.extensions.autodetection.enabled", "true")
    systemProperty("junit.jupiter.extensions.autodetection.include", "com.labos.*")
    outputs.dir(requirementResults)
    // Only this run's results may reach the validation report.
    val resultsDirectory = requirementResults.get().asFile
    doFirst { resultsDirectory.deleteRecursively() }
    testLogging {
        events("failed", "skipped")
        exceptionFormat = TestExceptionFormat.FULL
        showStackTraces = true
    }
}
