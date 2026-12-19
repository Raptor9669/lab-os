// Load tests of a running server (implementation guide §13.2, ADR-096): the morning peak at the
// desk, and scan to screen. They need the server, and the remembered sign-ins of the end-to-end
// tests, so they run on demand, never in `check`: `./gradlew :tools:performance:gatlingRun`.

plugins {
    id("labos.kotlin-conventions")
    alias(libs.plugins.gatling)
}

description = "Load tests of a running server: the morning peak and scan to screen"

dependencies {
    // Gatling's own JSON library, which it brings: no version of its own here.
    gatling("com.fasterxml.jackson.core:jackson-databind")
}

gatling {
    // Paths in the simulations, such as the remembered sign-ins, are from the repository's root.
    systemProperties = mapOf("labos.root" to rootDir.absolutePath)
}

// The simulations are this project's only code: detekt checks them as it checks main elsewhere.
detekt {
    source.setFrom("src/gatling/kotlin")
}

// They run on demand, but always compile, so a change to the API's shape shows here first.
tasks.check {
    dependsOn("compileGatlingKotlin")
}
