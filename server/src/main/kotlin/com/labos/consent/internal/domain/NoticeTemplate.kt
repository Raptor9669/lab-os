package com.labos.consent.internal.domain

import java.time.LocalDate

/** Counsel's approval of a notice template's text (plan §4, §9.2). */
data class NoticeApproval(
    /** Who approved it: the lawyer, and their firm. */
    val approvedBy: String,
    val approvedOn: LocalDate,
    /** The approval's own record, such as the opinion or engagement letter it was given in. */
    val reference: String,
)

/** One purpose as a notice describes it (DPDP: an itemised notice, plan §4.2). */
data class NoticePurposeText(
    /** The purpose's code, the same in every language; consents name it. */
    val code: String,
    val title: String,
    /** What the purpose is for, and the service it enables. */
    val description: List<String>,
    /** Each item of personal data used for it. */
    val data: List<String>,
)

data class NoticeSection(
    val heading: String,
    val paragraphs: List<String>,
)

/** A whole notice in one language, as a patient reads it. */
data class NoticeText(
    /** An ISO 639 code, such as `en` or `hi`. */
    val language: String,
    val title: String,
    val introduction: List<String>,
    val purposes: List<NoticePurposeText>,
    /** How to withdraw consent, exercise rights and complain, and anything else counsel requires. */
    val sections: List<NoticeSection>,
) {
    /** Every piece of text, for checking its placeholders. */
    fun strings(): Sequence<String> =
        sequence {
            yield(title)
            yieldAll(introduction)
            purposes.forEach { purpose ->
                yield(purpose.title)
                yieldAll(purpose.description)
                yieldAll(purpose.data)
            }
            sections.forEach { section ->
                yield(section.heading)
                yieldAll(section.paragraphs)
            }
        }

    /** The same notice with [transform] applied to every piece of text. */
    fun mapStrings(transform: (String) -> String): NoticeText =
        copy(
            title = transform(title),
            introduction = introduction.map(transform),
            purposes =
                purposes.map { purpose ->
                    purpose.copy(
                        title = transform(purpose.title),
                        description = purpose.description.map(transform),
                        data = purpose.data.map(transform),
                    )
                },
            sections = sections.map { section -> NoticeSection(transform(section.heading), section.paragraphs.map(transform)) },
        )
}

/**
 * A version of a notice template: the text counsel approved, in every language it comes in, with
 * placeholders for a lab's own details (REQ-CONS-001). A lab publishes its notice from one
 * ([render]). Templates are imported from consent/notices/, which checks them; a published version
 * never changes.
 */
data class NoticeTemplate(
    /** Which notice this is, such as `patient`. */
    val id: String,
    val version: Int,
    val approval: NoticeApproval,
    /** The purposes' codes, in the order every language lists them. */
    val purposes: List<String>,
    /** The notice in each language, in the order they are offered. */
    val texts: List<NoticeText>,
) {
    init {
        require(texts.isNotEmpty()) { "A notice template has at least one language" }
        require(texts.map { it.language }.toSet().size == texts.size) { "Each language appears once" }
        require(texts.all { text -> text.purposes.map { it.code } == purposes }) { "Every language lists the same purposes" }
    }

    val languages: List<String> get() = texts.map { it.language }

    /** The notice in every language, with [details] in place of the placeholders. */
    fun render(details: NoticeDetails): List<NoticeText> = texts.map { text -> text.mapStrings { NoticePlaceholders.fill(it, details) } }

    companion object {
        val ID_FORMAT = Regex("^[a-z][a-z0-9-]{0,31}$")
        val PURPOSE_FORMAT = Regex("^[a-z][a-z0-9-]{0,63}$")
        val LANGUAGE_FORMAT = Regex("^[a-z]{2,3}$")
    }
}
