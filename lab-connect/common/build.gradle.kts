plugins {
    id("labos.kotlin-library-conventions")
    `java-test-fixtures`
}

description =
    "What Lab Connect's agent and signing helper share: the channel, the device's key and certificate, and owner-only files (ADR-042, ADR-049)"

dependencies {
    api(project(":libs:connect-protocol"))
    api(libs.bouncycastle.pkix)
    implementation(libs.slf4j.api)

    testImplementation(project(":libs:testkit"))
    // The conventions put the BOM on the main and test source sets; the fixtures need it too.
    testFixturesImplementation(platform(libs.spring.boot.bom))
    testFixturesImplementation(libs.bouncycastle.pkix)
}
