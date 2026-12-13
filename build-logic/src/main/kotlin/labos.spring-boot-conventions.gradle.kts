// Conventions for Spring Boot applications: the server today, the edge-server profile later (plan §6.3).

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
    buildInfo()
}
