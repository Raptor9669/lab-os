plugins {
    id("labos.kotlin-conventions")
    id("labos.sbom-conventions")
    application
}

description =
    "Lab Connect's signing helper, on a signatory's PC with their DSC token: it signs the reports they authorise in Lab OS (implementation guide §10.4, ADR-049)"
version = "0.1.0"

application {
    mainClass.set("com.labos.labconnect.signer.MainKt")
    applicationName = "lab-connect-signer"
}

dependencies {
    implementation(project(":lab-connect:common"))
    implementation(libs.logback.classic)

    testImplementation(project(":libs:testkit"))
    testImplementation(testFixtures(project(":lab-connect:common")))
    testImplementation(testFixtures(project(":libs:connect-protocol")))
}

tasks.jar {
    // The helper reports this version in its hello.
    manifest { attributes("Implementation-Title" to "Lab Connect signing helper", "Implementation-Version" to project.version) }
}

tasks.test {
    // The PKCS #11 test needs SoftHSM2: CI installs it and names its library; it reads its
    // configuration from where SOFTHSM2_CONF says, which only the test's own JVM may be told.
    System.getenv("LABOS_SOFTHSM2_LIBRARY")?.let { library ->
        environment("LABOS_SOFTHSM2_LIBRARY", library)
        environment("SOFTHSM2_CONF", layout.buildDirectory.file("softhsm2/softhsm2.conf").get().asFile.absolutePath)
    }
}

// The signing helper the end-to-end tests run (web/e2e): built from the test sources, so it never
// ships, with a key store file for the token and an approver that types the PIN.
val testSignerJar by tasks.registering(Jar::class) {
    archiveBaseName.set("lab-connect-test-signer")
    from(sourceSets.test.map { it.output })
}

val testSignerClasspath = files(tasks.jar, testSignerJar) + sourceSets.test.get().runtimeClasspath.filter { it.isFile }

val testSignerScripts by tasks.registering(CreateStartScripts::class) {
    mainClass.set("com.labos.labconnect.signer.TestSignerKt")
    applicationName = "lab-connect-test-signer"
    outputDir = layout.buildDirectory.dir("test-signer-scripts").get().asFile
    classpath = testSignerClasspath
}

tasks.register<Sync>("installTestSigner") {
    description = "Installs the end-to-end tests' signing helper in build/test-signer."
    into(layout.buildDirectory.dir("test-signer"))
    from(testSignerScripts) { into("bin") }
    from(testSignerClasspath) { into("lib") }
}
