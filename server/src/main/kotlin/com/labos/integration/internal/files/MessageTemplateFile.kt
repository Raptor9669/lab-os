package com.labos.integration.internal.files

import com.labos.integration.internal.domain.MessageTemplate
import org.springframework.core.io.Resource
import tools.jackson.core.JacksonException
import tools.jackson.databind.DeserializationFeature
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue

/**
 * Reads the message templates file, integration/message-templates.yaml (its format is described at
 * the top of the file). A file that can't be read or breaks a rule stops the server, naming every
 * problem in it.
 */
internal object MessageTemplateFile {
    private val mapper =
        YAMLMapper
            .builder()
            .addModule(KotlinModule.Builder().build())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build()

    fun read(resource: Resource): List<MessageTemplate> {
        val document =
            try {
                resource.inputStream.use { mapper.readValue<TemplatesDocument>(it) }
            } catch (e: JacksonException) {
                throw IllegalStateException("Message templates ${resource.description} can't be read: ${e.originalMessage}", e)
            }
        val problems = problemsIn(document)
        check(problems.isEmpty()) { "Message templates ${resource.description} are invalid:\n" + problems.joinToString("\n") { "  $it" } }
        return document.templates.map { MessageTemplate(it.key, it.parameters.toSet(), it.text, it.links.toSet(), it.subject) }
    }

    private fun problemsIn(document: TemplatesDocument): List<String> =
        buildList {
            document.templates
                .groupBy { it.key }
                .filterValues { it.size > 1 }
                .keys
                .forEach { add("$it appears more than once") }
            document.templates.forEach { template ->
                val key = template.key
                if (!MessageTemplate.KEY_FORMAT.matches(key)) add("$key: the key must be a module, a dot, then a name")
                template.parameters
                    .filterNot(MessageTemplate.PARAMETER_FORMAT::matches)
                    .forEach { add("$key: parameter $it must be letters and digits, starting with a lower-case letter") }
                if (template.parameters.toSet().size < template.parameters.size) add("$key: a parameter is listed twice")
                (template.links - template.parameters.toSet()).forEach { add("$key: link $it is not a parameter") }
                if (MessageTemplate.DEFAULT_LANGUAGE !in template.text) add("$key: text.en is missing")
                template.text.forEach { (language, text) ->
                    if (!MessageTemplate.LANGUAGE_FORMAT.matches(language)) add("$key: $language is not a language code")
                    MessageTemplate.problemsIn(text, template.parameters.toSet()).forEach { add("$key: text.$language: $it") }
                }
                MessageTemplate
                    .subjectProblemsIn(template.subject, template.parameters.toSet(), template.text.keys)
                    .forEach { add("$key: $it") }
            }
        }

    private data class TemplatesDocument(
        val templates: List<TemplateDocument>,
    )

    private data class TemplateDocument(
        val key: String,
        val parameters: List<String>,
        val text: Map<String, String>,
        val links: List<String> = emptyList(),
        val subject: Map<String, String> = emptyMap(),
    )
}
