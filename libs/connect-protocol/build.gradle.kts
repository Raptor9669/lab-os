plugins {
    id("labos.kotlin-library-conventions")
    `java-test-fixtures`
}

description = "The Lab Connect protocol that the server and the agent share (implementation guide §11.3, ADR-042)"

dependencies {
    api(project(":libs:astm"))
    api(project(":libs:hl7"))
    api(libs.jackson.module.kotlin)
    implementation(libs.bouncycastle.pkix)

    testImplementation(project(":libs:testkit"))
    testImplementation(libs.json.schema.validator)
    // The conventions put the BOM on the main and test source sets; the fixtures need it too.
    testFixturesImplementation(platform(libs.spring.boot.bom))
    testFixturesImplementation(libs.bouncycastle.pkix)
}

// The protocol's JSON Schemas, which the tests check every message against.
val schemas = rootProject.layout.projectDirectory.dir("contracts/lab-connect")

tasks.test {
    inputs.dir(schemas).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("labos.lab-connect.schemas", schemas.asFile.absolutePath)
}
