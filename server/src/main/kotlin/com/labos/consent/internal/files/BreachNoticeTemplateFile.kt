package com.labos.consent.internal.files

import com.labos.consent.internal.domain.BoardTexts
import com.labos.consent.internal.domain.BreachNoticeTemplate
import com.labos.consent.internal.domain.BreachTemplateApproval
import com.labos.consent.internal.domain.BreachTemplateKind
import com.labos.consent.internal.domain.BreachTexts
import com.labos.consent.internal.domain.PatientsTexts
import org.springframework.core.io.Resource
import tools.jackson.core.JacksonException
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.module.kotlin.KotlinModule

/**
 * Reads breach notice templates, consent/breach-notices/<template>/<version>.yaml (the format is
 * in the README there). A template that can't be read or breaks a rule stops the server, naming
 * the file and every problem in it (REQ-CONS-009).
 */
internal object BreachNoticeTemplateFile {
    private val mapper =
        YAMLMapper
            .builder()
            .addModule(KotlinModule.Builder().build())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build()
    private val PLACEHOLDER = Regex("\\{([A-Za-z]+)}")
    private val LANGUAGE = Regex("^[a-z]{2,3}$")

    /** Every template in [resources]; two files may not hold the same version of one. */
    fun readAll(resources: List<Resource>): List<BreachNoticeTemplate<*>> {
        val templates = resources.map(::read)
        val repeated = templates.groupBy { "${it.kind.code} v${it.version}" }.filterValues { it.size > 1 }.keys
        check(repeated.isEmpty()) { "Two files hold the same breach notice template version: ${repeated.joinToString()}" }
        return templates.sortedWith(compareBy({ it.kind }, { it.version }))
    }

    fun read(resource: Resource): BreachNoticeTemplate<*> {
        val template =
            try {
                val document = resource.inputStream.use { mapper.readValue(it, TemplateDocument::class.java) }
                val kind =
                    BreachTemplateKind.fromCode(document.template)
                        ?: invalid(resource, listOf("template must be patients or board, not ${document.template}"))
                val type = if (kind == BreachTemplateKind.PATIENTS) PatientsTexts::class.java else BoardTexts::class.java
                BreachNoticeTemplate(
                    kind = kind,
                    version = document.version,
                    approval = document.approval,
                    texts = document.text.mapValues { (_, node) -> mapper.treeToValue(node, type) as BreachTexts },
                )
            } catch (e: JacksonException) {
                throw IllegalStateException("Breach notice template ${resource.description} can't be read: ${e.originalMessage}", e)
            }
        val problems = problemsIn(template)
        if (problems.isNotEmpty()) invalid(resource, problems)
        return template
    }

    private fun problemsIn(template: BreachNoticeTemplate<*>): List<String> =
        buildList {
            if (template.version < 1) add("version must be 1 or more")
            if (template.approval.approvedBy.isBlank()) add("approval.approvedBy is blank")
            if (template.approval.reference.isBlank()) add("approval.reference is blank")
            if (BreachNoticeTemplate.DEFAULT_LANGUAGE !in template.texts) add("text has no ${BreachNoticeTemplate.DEFAULT_LANGUAGE}")
            template.texts.forEach { (language, texts) ->
                val path = "text.$language"
                if (!LANGUAGE.matches(language)) add("$path: the language must be an ISO 639 code, such as hi")
                addAll(texts.codes.problems("$path.codes", withSteps = texts is PatientsTexts))
                texts.strings(path).forEach { string ->
                    if (string.value.isBlank()) add("${string.path} is blank")
                    PLACEHOLDER
                        .findAll(string.value)
                        .map { it.groupValues[1] }
                        .filterNot { it in string.placeholders }
                        .forEach { add("${string.path} can't use the placeholder {$it}") }
                    if (PLACEHOLDER.replace(string.value, "").any { it == '{' || it == '}' }) {
                        add("${string.path} has a brace that is not part of a placeholder")
                    }
                }
            }
        }

    private fun invalid(
        resource: Resource,
        problems: List<String>,
    ): Nothing =
        throw IllegalStateException(
            "Breach notice template ${resource.description} is invalid:\n" +
                problems.joinToString("\n") {
                    "  $it"
                },
        )

    private data class TemplateDocument(
        val template: String,
        val version: Int,
        val approval: BreachTemplateApproval,
        /** The notice in each language, in the order they are offered. */
        val text: LinkedHashMap<String, JsonNode>,
    )
}
