package com.labos.consent.internal.files

import com.labos.consent.internal.domain.NoticeApproval
import com.labos.consent.internal.domain.NoticePlaceholders
import com.labos.consent.internal.domain.NoticePurposeText
import com.labos.consent.internal.domain.NoticeSection
import com.labos.consent.internal.domain.NoticeTemplate
import com.labos.consent.internal.domain.NoticeText
import org.springframework.core.io.Resource
import tools.jackson.core.JacksonException
import tools.jackson.databind.DeserializationFeature
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue
import java.time.LocalDate

/**
 * Reads notice templates, consent/notices/<template>/<version>.yaml (the format is in the README
 * there). A template that can't be read or breaks a rule stops the server, naming the file and
 * every problem in it (REQ-CONS-001). Each piece of text is kept on one line, trimmed, with single
 * spaces, however the YAML wraps it.
 */
internal object NoticeTemplateFile {
    private val mapper =
        YAMLMapper
            .builder()
            .addModule(KotlinModule.Builder().build())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build()
    private val SPACES = Regex("\\s+")

    /** Every template in [resources], by template and version; two files may not hold the same version. */
    fun readAll(resources: List<Resource>): List<NoticeTemplate> {
        val templates = resources.map(::read)
        val repeated = templates.groupBy { "${it.id} v${it.version}" }.filterValues { it.size > 1 }.keys
        check(repeated.isEmpty()) { "Two files hold the same notice template version: ${repeated.joinToString()}" }
        return templates.sortedWith(compareBy({ it.id }, { it.version }))
    }

    fun read(resource: Resource): NoticeTemplate {
        val document =
            try {
                resource.inputStream.use { mapper.readValue<TemplateDocument>(it) }
            } catch (e: JacksonException) {
                throw IllegalStateException("Notice template ${resource.description} can't be read: ${e.originalMessage}", e)
            }
        val problems = problemsIn(document)
        check(problems.isEmpty()) { "Notice template ${resource.description} is invalid:\n" + problems.joinToString("\n") { "  $it" } }
        return document.toTemplate()
    }

    private fun problemsIn(document: TemplateDocument): List<String> =
        buildList {
            if (!NoticeTemplate.ID_FORMAT.matches(
                    document.template,
                )
            ) {
                add("template must be lower-case letters, digits and hyphens, at most 32")
            }
            if (document.version < 1) add("version must be 1 or more")
            if (document.approval.approvedBy.isBlank()) add("approval.approvedBy is blank")
            if (document.approval.reference.isBlank()) add("approval.reference is blank")
            if (document.purposes.isEmpty()) add("purposes is empty")
            document.purposes.filterNot(NoticeTemplate.PURPOSE_FORMAT::matches).forEach {
                add("purpose $it must be lower-case letters, digits and hyphens")
            }
            document.purposes.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.forEach { add("purpose $it is listed twice") }
            if (document.text.isEmpty()) add("text has no language")
            if (document.text.values.map { it.sections.size }.toSet().size > 1) add("every language must have the same number of sections")
            document.text.forEach { (language, text) -> addAll(problemsIn(language, text, document.purposes)) }
        }

    private fun problemsIn(
        language: String,
        text: TextDocument,
        purposes: List<String>,
    ): List<String> =
        buildList {
            if (!NoticeTemplate.LANGUAGE_FORMAT.matches(language)) add("text.$language: the language must be an ISO 639 code, such as hi")
            (purposes - text.purposes.keys).forEach { add("text.$language.purposes is missing $it") }
            (text.purposes.keys - purposes.toSet()).forEach { add("text.$language.purposes.$it is not one of the template's purposes") }
            if (text.introduction.isEmpty()) add("text.$language.introduction is empty")
            if (text.sections.isEmpty()) add("text.$language.sections is empty")
            text.purposes.forEach { (code, purpose) ->
                if (purpose.description.isEmpty()) add("text.$language.purposes.$code.description is empty")
                if (purpose.data.isEmpty()) add("text.$language.purposes.$code.data is empty")
            }
            text.sections.forEachIndexed { index, section ->
                if (section.paragraphs.isEmpty()) add("text.$language.sections[$index].paragraphs is empty")
            }
            text.strings("text.$language").forEach { (path, value) ->
                if (value.isBlank()) add("$path is blank")
                NoticePlaceholders.problemsIn(value).forEach { add("$path has $it") }
            }
        }

    private fun TemplateDocument.toTemplate(): NoticeTemplate =
        NoticeTemplate(
            id = template,
            version = version,
            approval = NoticeApproval(clean(approval.approvedBy), approval.approvedOn, clean(approval.reference)),
            purposes = purposes,
            texts =
                text.map { (language, text) ->
                    NoticeText(
                        language = language,
                        title = clean(text.title),
                        introduction = text.introduction.map(::clean),
                        purposes =
                            purposes.map { code ->
                                val purpose = text.purposes.getValue(code)
                                NoticePurposeText(code, clean(purpose.title), purpose.description.map(::clean), purpose.data.map(::clean))
                            },
                        sections = text.sections.map { NoticeSection(clean(it.heading), it.paragraphs.map(::clean)) },
                    )
                },
        )

    private fun clean(text: String): String = text.trim().replace(SPACES, " ")

    private data class TemplateDocument(
        val template: String,
        val version: Int,
        val approval: ApprovalDocument,
        val purposes: List<String>,
        /** The notice in each language, in the order they are offered. */
        val text: Map<String, TextDocument>,
    )

    private data class ApprovalDocument(
        val approvedBy: String,
        val approvedOn: LocalDate,
        val reference: String,
    )

    private data class TextDocument(
        val title: String,
        val introduction: List<String>,
        val purposes: Map<String, PurposeDocument>,
        val sections: List<SectionDocument>,
    ) {
        /** Every piece of text, with where it is, for the problems found in it. */
        fun strings(path: String): Sequence<Pair<String, String>> =
            sequence {
                yield("$path.title" to title)
                introduction.forEachIndexed { index, paragraph -> yield("$path.introduction[$index]" to paragraph) }
                purposes.forEach { (code, purpose) ->
                    yield("$path.purposes.$code.title" to purpose.title)
                    purpose.description.forEachIndexed {
                        index,
                        paragraph,
                        ->
                        yield("$path.purposes.$code.description[$index]" to paragraph)
                    }
                    purpose.data.forEachIndexed { index, item -> yield("$path.purposes.$code.data[$index]" to item) }
                }
                sections.forEachIndexed { index, section ->
                    yield("$path.sections[$index].heading" to section.heading)
                    section.paragraphs.forEachIndexed { at, paragraph -> yield("$path.sections[$index].paragraphs[$at]" to paragraph) }
                }
            }
    }

    private data class PurposeDocument(
        val title: String,
        val description: List<String>,
        val data: List<String>,
    )

    private data class SectionDocument(
        val heading: String,
        val paragraphs: List<String>,
    )
}
