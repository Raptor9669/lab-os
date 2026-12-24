pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    // Lets Gradle download the JDK toolchain (JDK 25) on machines that don't have it.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

rootProject.name = "lab-os"

include(
    ":contracts",
    ":server",
    ":libs:testkit",
    ":libs:astm",
    ":libs:hl7",
    ":libs:connect-protocol",
    ":lab-connect:common",
    ":lab-connect:agent",
    ":lab-connect:signer",
    ":tools:validation-report",
    ":tools:performance",
)
