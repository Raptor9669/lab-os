// The traceability matrix (implementation guide §13.1, §13.5): the requirement registry joined with
// every project's test results. It runs in `check`, so a high-risk requirement without a passing
// test fails the build.

plugins {
    id("labos.kotlin-conventions")
    application
}

description = "Builds the traceability matrix from the requirement registry and the test results"

application {
    mainClass.set("com.labos.tools.validationreport.MainKt")
}

dependencies {
    implementation(project(":libs:testkit"))
    implementation(libs.jackson.module.kotlin)
    implementation(libs.jackson.dataformat.yaml)
}

val requirementResults = configurations.dependencyScope("requirementResults")
val requirementResultFolders =
    configurations.resolvable("requirementResultFolders") {
        extendsFrom(requirementResults.get())
        attributes { attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category::class.java, "requirement-results")) }
    }

dependencies {
    // Every project whose tests verify requirements.
    "requirementResults"(project(":server"))
    "requirementResults"(project(":libs:testkit"))
    "requirementResults"(project(":libs:astm"))
    "requirementResults"(project(":libs:hl7"))
    "requirementResults"(project(":libs:connect-protocol"))
    "requirementResults"(project(":lab-connect:agent"))
    "requirementResults"(project(":tools:validation-report"))
}

val validationReport by tasks.registering(JavaExec::class) {
    description = "Builds the traceability matrix and fails on uncovered high-risk requirements."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)

    val registry = layout.settingsDirectory.dir("docs/requirements")
    val results = objects.fileCollection().from(requirementResultFolders)
    val output = layout.buildDirectory.dir("validation-report")
    inputs.dir(registry).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(results).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(output)
    argumentProviders.add {
        listOf("--registry", registry.asFile.absolutePath, "--output", output.get().asFile.absolutePath) +
            results.files.flatMap { listOf("--results", it.absolutePath) }
    }
}

tasks.check {
    dependsOn(validationReport)
}

// The release's validation pack (guide §13.5, ADR-095): the matrix with the journeys' results, the
// release's changes and notes, and the sign-off. Run the journeys on this commit first. Properties:
// -Prelease=<version>, -PpreviousRelease=<git tag> for the changes, -PgoLive=true for a lab's go-live.
val previousRelease = providers.gradleProperty("previousRelease")
val previousRegistryDirectory = layout.buildDirectory.dir("previous-registry")

val previousRegistry by tasks.registering(Exec::class) {
    description = "Extracts the requirement registry of -PpreviousRelease from git."
    val tag = previousRelease
    onlyIf("-PpreviousRelease is given") { tag.isPresent }
    val directory = previousRegistryDirectory.get().asFile
    outputs.dir(directory)
    outputs.upToDateWhen { false }
    workingDir = rootDir
    commandLine(
        "sh",
        "-c",
        "rm -rf \"$1\" && mkdir -p \"$1\" && git archive \"$2\" docs/requirements | tar -x -C \"$1\"",
        "sh",
        directory.absolutePath,
        tag.getOrElse("HEAD"),
    )
}

val validationPack by tasks.registering(JavaExec::class) {
    description = "Builds the release's validation pack from every test layer's results, the journeys' included."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    dependsOn(previousRegistry)

    val registry = layout.settingsDirectory.dir("docs/requirements")
    val results = objects.fileCollection().from(requirementResultFolders)
    val journeys = layout.settingsDirectory.dir("web/e2e/requirement-results")
    val notes = layout.settingsDirectory.file("docs/validation/release.yaml")
    val output = layout.buildDirectory.dir("validation-pack")
    val version = providers.gradleProperty("release").orElse("unreleased")
    val goLive = providers.gradleProperty("goLive").orElse("false")
    val commit = providers.exec { commandLine("git", "rev-parse", "HEAD") }.standardOutput.asText.map { it.trim() }
    val draft = providers.exec { commandLine("git", "status", "--porcelain") }.standardOutput.asText.map { it.isNotBlank().toString() }
    val previousRequirements = previousRegistryDirectory.get().dir("docs/requirements").asFile.absolutePath
    val previous = previousRelease.map { previousRequirements }
    inputs.files(results).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(output)
    // It says which commit it was built from, and whether that commit had uncommitted changes.
    outputs.upToDateWhen { false }
    argumentProviders.add {
        listOf("--registry", registry.asFile.absolutePath, "--output", output.get().asFile.absolutePath) +
            results.files.flatMap { listOf("--results", it.absolutePath) } +
            listOf("--release", version.get(), "--commit", commit.get(), "--draft", draft.get(), "--go-live", goLive.get()) +
            listOf("--journeys", journeys.asFile.absolutePath, "--notes", notes.asFile.absolutePath) +
            (previous.orNull?.let { listOf("--previous-registry", it) } ?: emptyList())
    }
}
