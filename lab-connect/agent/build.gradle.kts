plugins {
    id("labos.kotlin-conventions")
    id("labos.sbom-conventions")
    application
}

description =
    "Lab Connect, the agent on a lab's PC that links its analyzers and label printers to the cloud (implementation guide §11, ADR-042, ADR-043)"
version = "0.1.0"

application {
    mainClass.set("com.labos.labconnect.agent.MainKt")
    applicationName = "lab-connect"
    // SQLite, DPAPI and the serial port are native libraries.
    applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED")
}

dependencies {
    implementation(project(":lab-connect:common"))
    implementation(libs.logback.classic)
    // Lays a report's PDF out for the PC's print service (guide §11.7, ADR-082).
    implementation(libs.pdfbox)
    // The encrypted buffer (guide §11.4, ADR-122).
    implementation(libs.sqlite.jdbc)
    implementation(libs.tink)
    implementation(libs.jna.platform)
    // Analyzers on a serial port (guide §11.5, ADR-124).
    implementation(libs.jserialcomm)

    testImplementation(project(":libs:testkit"))
    testImplementation(testFixtures(project(":lab-connect:common")))
}

tasks.jar {
    // The agent reports this version in its hello.
    manifest { attributes("Implementation-Title" to "Lab Connect", "Implementation-Version" to project.version) }
}

// The replay corpus: the tests replay every recording in it (implementation guide §11.6).
val corpus = rootProject.layout.projectDirectory.dir("tools/replay/corpus")

tasks.test {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    inputs.dir(corpus).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("labos.replay.corpus", corpus.asFile.absolutePath)
}
