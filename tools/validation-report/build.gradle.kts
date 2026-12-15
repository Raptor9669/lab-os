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
    "requirementResults"(project(":libs:connect-protocol"))
    "requirementResults"(project(":lab-connect:agent"))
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
