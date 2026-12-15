plugins {
    id("labos.kotlin-library-conventions")
}

description = "The Lab Connect protocol that the server and the agent share (implementation guide §11.3, ADR-042)"

dependencies {
    api(project(":libs:astm"))
    api(libs.jackson.module.kotlin)

    testImplementation(project(":libs:testkit"))
    testImplementation(libs.json.schema.validator)
}

// The protocol's JSON Schemas, which the tests check every message against.
val schemas = rootProject.layout.projectDirectory.dir("contracts/lab-connect")

tasks.test {
    inputs.dir(schemas).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("labos.lab-connect.schemas", schemas.asFile.absolutePath)
}
