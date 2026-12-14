package com.labos.consent.internal.files

import com.labos.consent.internal.domain.ProcessingDescription
import org.springframework.core.io.Resource
import tools.jackson.core.JacksonException
import tools.jackson.databind.DeserializationFeature
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue

/**
 * Reads the processing description, consent/processing.yaml (its format is described at the top
 * of the file). A file that can't be read or leaves something out stops the server, naming every
 * problem in it (REQ-CONS-010).
 */
internal object ProcessingDescriptionFile {
    private val mapper =
        YAMLMapper
            .builder()
            .addModule(KotlinModule.Builder().build())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build()
    private val SPACES = Regex("\\s+")

    fun read(resource: Resource): ProcessingDescription {
        val description =
            try {
                resource.inputStream.use { mapper.readValue<ProcessingDescription>(it) }
            } catch (e: JacksonException) {
                throw IllegalStateException("Processing description ${resource.description} can't be read: ${e.originalMessage}", e)
            }
        val problems = problemsIn(description)
        check(problems.isEmpty()) {
            "Processing description ${resource.description} is invalid:\n" + problems.joinToString("\n") { "  $it" }
        }
        return description.copy(
            purposeBasis = clean(description.purposeBasis),
            principals = description.principals.map(::clean),
            processors =
                description.processors.map {
                    it.copy(name = clean(it.name), service = clean(it.service), location = clean(it.location))
                },
            safeguards = description.safeguards.map(::clean),
            storage = clean(description.storage),
        )
    }

    private fun problemsIn(description: ProcessingDescription): List<String> =
        buildList {
            if (description.purposeBasis.isBlank()) add("purposeBasis is blank")
            if (description.storage.isBlank()) add("storage is blank")
            if (description.principals.isEmpty()) add("principals is empty")
            if (description.processors.isEmpty()) add("processors is empty")
            if (description.safeguards.isEmpty()) add("safeguards is empty")
            description.principals.forEachIndexed { index, principal -> if (principal.isBlank()) add("principals[$index] is blank") }
            description.safeguards.forEachIndexed { index, safeguard -> if (safeguard.isBlank()) add("safeguards[$index] is blank") }
            description.processors.forEachIndexed { index, processor ->
                if (processor.name.isBlank()) add("processors[$index].name is blank")
                if (processor.service.isBlank()) add("processors[$index].service is blank")
                if (processor.location.isBlank()) add("processors[$index].location is blank")
            }
        }

    private fun clean(text: String): String = text.trim().replace(SPACES, " ")
}
