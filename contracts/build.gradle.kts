import org.openapitools.generator.gradle.plugin.tasks.GenerateTask

// Server interfaces generated from the staff API contract (implementation guide §7.1).
//
// Each module's contract, openapi/<module>/<module>.yaml, generates interfaces and models into
// that module's internal web package, so only the module itself can use them. The generated code
// compiles here, apart from the server, so the server keeps its strict compiler and lint settings.

plugins {
    id("labos.generated-code-conventions")
}

description = "Generated server interfaces for the staff API contract"

dependencies {
    api("org.springframework:spring-web")
    api("org.springframework:spring-context")
    api("jakarta.validation:jakarta.validation-api")
    api("com.fasterxml.jackson.core:jackson-annotations")
}

val modules: List<String> =
    layout.projectDirectory
        .dir("openapi")
        .asFile
        .listFiles()
        .orEmpty()
        .filter { it.isDirectory && it.resolve("${it.name}.yaml").isFile }
        .map { it.name }
        .sorted()

val generators =
    modules.map { module ->
        tasks.register<GenerateTask>("generate${module.replaceFirstChar(Char::uppercase)}Api") {
            description = "Generates the $module module's server interfaces from its OpenAPI contract."
            group = "build"
            generatorName.set("kotlin-spring")
            inputSpec.set(layout.projectDirectory.file("openapi/$module/$module.yaml").asFile.path)
            outputDir.set(
                layout.buildDirectory
                    .dir("generated/openapi/$module")
                    .get()
                    .asFile.path,
            )
            apiPackage.set("com.labos.$module.internal.web.api")
            modelPackage.set("com.labos.$module.internal.web.api.model")
            generateApiTests.set(false)
            generateModelTests.set(false)
            generateApiDocumentation.set(false)
            generateModelDocumentation.set(false)
            cleanupOutput.set(true)
            // Interfaces and models only: the supporting files serve default method bodies, which
            // skipDefaultInterface turns off.
            globalProperties.set(mapOf("apis" to "", "models" to ""))
            configOptions.set(
                mapOf(
                    "interfaceOnly" to "true",
                    "skipDefaultInterface" to "true",
                    "useSpringBoot3" to "true",
                    "useBeanValidation" to "true",
                    "useTags" to "true",
                    "documentationProvider" to "none",
                    "annotationLibrary" to "none",
                    "requestMappingMode" to "none",
                    "exceptionHandler" to "false",
                    "gradleBuildFile" to "false",
                    "enumPropertyNaming" to "UPPERCASE",
                    "sourceFolder" to "src/main/kotlin",
                ),
            )
            // Shared schemas live in openapi/common; every module's contract may reference them.
            inputs.dir(layout.projectDirectory.dir("openapi/common")).withPathSensitivity(PathSensitivity.RELATIVE)
        }
    }

sourceSets {
    main {
        generators.forEach { generator ->
            kotlin.srcDir(generator.map { "${it.outputDir.get()}/src/main/kotlin" })
        }
    }
}
