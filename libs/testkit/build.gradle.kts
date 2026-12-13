plugins {
    id("labos.kotlin-library-conventions")
}

description = "Synthetic Indian test data and requirement traceability for tests (implementation guide §13)"

dependencies {
    api("org.junit.jupiter:junit-jupiter-api")
    implementation("org.junit.platform:junit-platform-launcher")
    implementation(libs.jackson.module.kotlin)
    implementation("ch.qos.logback:logback-classic")
}
