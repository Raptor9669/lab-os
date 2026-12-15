plugins {
    id("labos.kotlin-conventions")
    application
}

description = "Lab Connect, the agent on a lab's PC that prints the labels the cloud sends (implementation guide §11, ADR-042)"
version = "0.1.0"

application {
    mainClass.set("com.labos.labconnect.agent.MainKt")
    applicationName = "lab-connect"
}

dependencies {
    implementation(project(":libs:connect-protocol"))
    implementation(libs.bouncycastle.pkix)
    implementation(libs.logback.classic)

    testImplementation(project(":libs:testkit"))
}

tasks.jar {
    // The agent reports this version in its hello.
    manifest { attributes("Implementation-Title" to "Lab Connect", "Implementation-Version" to project.version) }
}
