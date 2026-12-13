// Conventions for Spring Boot applications: the server today, the edge-server profile later (plan §6.3).

import org.cyclonedx.gradle.CyclonedxDirectTask

plugins {
    id("labos.kotlin-conventions")
    id("org.jetbrains.kotlin.plugin.spring")
    id("org.springframework.boot")
    id("org.cyclonedx.bom")
}

val catalog = the<VersionCatalogsExtension>().named("libs")

dependencies {
    "implementation"(platform(catalog.findLibrary("spring-modulith-bom").get()))
    "implementation"(catalog.findLibrary("kotlin-reflect").get())
}

springBoot {
    // Without the build time, so an unchanged build is up to date and its jar is reproducible.
    buildInfo { excludes.set(setOf("time")) }
}

// The SBOM, which the jar carries and CI scans, lists what ships: the runtime classpath, not the
// build tools or test libraries.
tasks.withType<CyclonedxDirectTask>().configureEach {
    includeConfigs.set(listOf("runtimeClasspath"))
}
