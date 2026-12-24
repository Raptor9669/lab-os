plugins {
    id("labos.kotlin-library-conventions")
}

description = "HL7 v2 over MLLP: reading analyzers' results and acknowledging them, for Lab Connect (implementation guide §11.5, ADR-125)"

dependencies {
    // The line, and what a message says, are the same for every analyzer.
    api(project(":libs:astm"))
    implementation(libs.hapi.base)
    // Reads the dialect files.
    implementation(libs.jackson.module.kotlin)

    testImplementation(project(":libs:testkit"))
}
