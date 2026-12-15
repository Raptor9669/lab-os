plugins {
    id("labos.kotlin-library-conventions")
}

description = "CLSI LIS01-A2 framing, LIS02-A2 records and analyzer dialects, for Lab Connect (implementation guide §11.5, ADR-043)"

dependencies {
    // Reads the dialect files.
    implementation(libs.jackson.module.kotlin)

    testImplementation(project(":libs:testkit"))
}
