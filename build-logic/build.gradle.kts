plugins {
    `kotlin-dsl`
}

dependencies {
    implementation(libs.gradle.kotlin)
    implementation(libs.gradle.kotlin.allopen)
    implementation(libs.gradle.spring.boot)
    implementation(libs.gradle.ktlint)
    implementation(libs.gradle.detekt)
    implementation(libs.gradle.openapi.generator)
    implementation(libs.gradle.cyclonedx)

    // The jOOQ code generator runs the real migrations in a throwaway PostgreSQL container.
    implementation(platform(libs.testcontainers.bom))
    implementation(libs.testcontainers.postgresql)
    implementation(libs.flyway.core)
    implementation(libs.flyway.postgresql)
    implementation(libs.postgresql)
    implementation(libs.jooq.codegen)
    implementation(libs.jooq.meta)
}
