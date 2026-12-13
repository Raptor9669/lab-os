// Conventions for projects that only compile generated code, such as the API contract interfaces.
// Generated code isn't held to our lint rules, and its compiler warnings don't fail the build.

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.spring")
    `java-library`
}

val catalog = the<VersionCatalogsExtension>().named("libs")

kotlin {
    jvmToolchain(
        catalog
            .findVersion("java")
            .get()
            .requiredVersion
            .toInt(),
    )
    compilerOptions {
        freeCompilerArgs.add("-Xjsr305=strict")
    }
}

dependencies {
    "api"(platform(catalog.findLibrary("spring-boot-bom").get()))
}
