// Conventions for Spring Boot applications: the server today, the edge-server profile later (plan §6.3).


plugins {
    id("labos.kotlin-conventions")
    id("org.jetbrains.kotlin.plugin.spring")
    id("org.springframework.boot")
    id("labos.sbom-conventions")
}

val catalog = the<VersionCatalogsExtension>().named("libs")

dependencies {
    "implementation"(platform(catalog.findLibrary("spring-modulith-bom").get()))
    "implementation"(catalog.findLibrary("kotlin-reflect").get())
    constraints {
        listOf("tomcat-embed-core", "tomcat-embed-el", "tomcat-embed-websocket").forEach { module ->
            "implementation"("org.apache.tomcat.embed:$module:${catalog.findVersion("tomcat").get()}") {
                because("the Spring Boot BOM manages a Tomcat with CVE-2026-118028")
            }
        }
    }
}

springBoot {
    // Without the build time, so an unchanged build is up to date and its jar is reproducible.
    buildInfo { excludes.set(setOf("time")) }
}
