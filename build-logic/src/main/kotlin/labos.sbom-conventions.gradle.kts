// The SBOM of something that ships: the server, and what runs on a lab's PCs. CI scans each one.

import org.cyclonedx.gradle.CyclonedxDirectTask

plugins {
    id("org.cyclonedx.bom")
}

// It lists what ships: the runtime classpath, not the build tools or test libraries.
tasks.withType<CyclonedxDirectTask>().configureEach {
    includeConfigs.set(listOf("runtimeClasspath"))
}
