package com.labos.consent.internal.domain

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * The breach notice templates counsel approves (ADR-034): one for the affected patients, in each
 * of their languages, and one for the Board. Each gives a text for every code an assessment names.
 */
enum class BreachTemplateKind(
    val code: String,
) {
    PATIENTS("patients"),
    BOARD("board"),
    ;

    companion object {
        fun fromCode(code: String): BreachTemplateKind? = entries.firstOrNull { it.code == code }
    }
}

data class BreachTemplateApproval(
    val approvedBy: String,
    val approvedOn: LocalDate,
    val reference: String,
)

/** A breach notice template, one version of it, with its text in each language. */
data class BreachNoticeTemplate<T : BreachTexts>(
    val kind: BreachTemplateKind,
    val version: Int,
    val approval: BreachTemplateApproval,
    /** By language, in the order they are offered; English always. */
    val texts: Map<String, T>,
) {
    fun textIn(language: String): Pair<String, T> =
        texts[language]?.let { language to it } ?: (DEFAULT_LANGUAGE to texts.getValue(DEFAULT_LANGUAGE))

    companion object {
        const val DEFAULT_LANGUAGE = "en"
    }
}

/** A text in a template, where it is, and the placeholders it may use. */
data class TemplateString(
    val path: String,
    val value: String,
    val placeholders: Set<String> = emptySet(),
)

/** A template's text in one language. */
sealed interface BreachTexts {
    val codes: BreachCodeTexts

    /** Every text, for the checks a template must pass. */
    fun strings(path: String): List<TemplateString>
}

/** When it happened, in the words for each case: between two days, on one, from one, before one, or not known. */
data class TimingTexts(
    val between: String,
    val on: String,
    val since: String,
    val before: String,
    val unknown: String,
    val aware: String,
) {
    fun strings(path: String): List<TemplateString> =
        listOf(
            TemplateString("$path.between", between, setOf(FROM, UNTIL)),
            TemplateString("$path.on", on, setOf(FROM)),
            TemplateString("$path.since", since, setOf(FROM)),
            TemplateString("$path.before", before, setOf(UNTIL)),
            TemplateString("$path.unknown", unknown),
            TemplateString("$path.aware", aware, setOf(AWARE)),
        )

    companion object {
        const val FROM = "from"
        const val UNTIL = "until"
        const val AWARE = "aware"
    }
}

/** A list in a notice: its heading, and what it says when there is nothing in it. */
data class ListTexts(
    val heading: String,
    val none: String,
) {
    fun strings(path: String): List<TemplateString> = listOf(TemplateString("$path.heading", heading), TemplateString("$path.none", none))
}

/** A text for each code: kinds, data, consequences, measures and, for patients, steps. */
data class BreachCodeTexts(
    val kind: Map<String, String>,
    val data: Map<String, String>,
    val consequence: Map<String, String>,
    val measure: Map<String, String>,
    val step: Map<String, String> = emptyMap(),
) {
    fun of(code: BreachCode): String =
        when (code) {
            is BreachKind -> kind
            is BreachData -> data
            is BreachConsequence -> consequence
            is BreachMeasure -> measure
            is BreachStep -> step
            else -> error("Unknown code ${code.code}")
        }.getValue(code.code)

    /** What is missing or unknown, given whether [withSteps] the template says what patients can do. */
    fun problems(
        path: String,
        withSteps: Boolean,
    ): List<String> =
        buildList {
            fun check(
                name: String,
                texts: Map<String, String>,
                codes: List<BreachCode>,
            ) {
                val known = codes.map { it.code }.toSet()
                (known - texts.keys).sorted().forEach { add("$path.$name is missing $it") }
                (texts.keys - known).sorted().forEach { add("$path.$name.$it is not a code") }
            }
            check("kind", kind, BreachKind.entries)
            check("data", data, BreachData.entries)
            check("consequence", consequence, BreachConsequence.entries)
            check("measure", measure, BreachMeasure.entries)
            if (withSteps) {
                check("step", step, BreachStep.entries)
            } else if (step.isNotEmpty()) {
                add("$path.step is for patients only")
            }
        }

    fun strings(path: String): List<TemplateString> =
        listOf(
            "kind" to kind,
            "data" to data,
            "consequence" to consequence,
            "measure" to measure,
            "step" to step,
        ).flatMap { (name, texts) ->
            texts.map { (code, text) -> TemplateString("$path.$name.$code", text) }
        }
}

/** The patients' notice in one language: what DPDP Rule 7(1) says each affected patient is told. */
data class PatientsTexts(
    val title: String,
    val drill: String,
    val introduction: String,
    val happened: String,
    val involved: String,
    val timing: TimingTexts,
    val consequences: ListTexts,
    val measures: ListTexts,
    val steps: ListTexts,
    val contactHeading: String,
    val contact: String,
    override val codes: BreachCodeTexts,
) : BreachTexts {
    override fun strings(path: String): List<TemplateString> =
        listOf(
            TemplateString("$path.title", title),
            TemplateString("$path.drill", drill),
            TemplateString("$path.introduction", introduction, setOf(FIDUCIARY_NAME)),
            TemplateString("$path.happened", happened),
            TemplateString("$path.involved", involved),
            TemplateString("$path.contactHeading", contactHeading),
            TemplateString("$path.contact", contact, setOf(FIDUCIARY_NAME, CONTACT_EMAIL, CONTACT_PHONE)),
        ) + timing.strings("$path.timing") + consequences.strings("$path.consequences") + measures.strings("$path.measures") +
            steps.strings("$path.steps") + codes.strings("$path.codes")
}

/** The headings of the Board's notices, in the order DPDP Rules 7(2) lists what it is told. */
data class BoardHeadings(
    val nature: String,
    val extent: String,
    val timing: String,
    val location: String,
    val impact: String,
    val facts: String,
    val mitigation: String,
    val findings: String,
    val remedial: String,
    val intimations: String,
    val contact: String,
) {
    fun strings(path: String): List<TemplateString> =
        listOf(
            "nature" to nature,
            "extent" to extent,
            "timing" to timing,
            "location" to location,
            "impact" to impact,
            "facts" to facts,
            "mitigation" to mitigation,
            "findings" to findings,
            "remedial" to remedial,
            "intimations" to intimations,
            "contact" to contact,
        ).map { (name, text) -> TemplateString("$path.$name", text) }
}

/** What the Board's report says of the patients told, by how many were told, wait, have no number, or a drill held. */
data class IntimationTexts(
    val told: String,
    val waiting: String,
    val unreachable: String,
    val held: String,
    val none: String,
) {
    fun strings(path: String): List<TemplateString> =
        listOf(
            TemplateString("$path.told", told, setOf(TOLD, FIRST, LAST)),
            TemplateString("$path.waiting", waiting, setOf(WAITING)),
            TemplateString("$path.unreachable", unreachable, setOf(UNREACHABLE)),
            TemplateString("$path.held", held, setOf(HELD)),
            TemplateString("$path.none", none),
        )

    companion object {
        const val TOLD = "told"
        const val FIRST = "first"
        const val LAST = "last"
        const val WAITING = "waiting"
        const val UNREACHABLE = "unreachable"
        const val HELD = "held"
    }
}

/** The Board's notices in one language: the intimation of DPDP Rules 7(2)(a), and the report of 7(2)(b). */
data class BoardTexts(
    val drill: String,
    val intimationTitle: String,
    val intimationIntroduction: String,
    val reportTitle: String,
    val reportIntroduction: String,
    val headings: BoardHeadings,
    val extent: String,
    val timing: TimingTexts,
    val locationUnknown: String,
    val findingsNone: String,
    val intimations: IntimationTexts,
    val contact: String,
    override val codes: BreachCodeTexts,
) : BreachTexts {
    override fun strings(path: String): List<TemplateString> =
        listOf(
            TemplateString("$path.drill", drill),
            TemplateString("$path.intimationTitle", intimationTitle),
            TemplateString("$path.intimationIntroduction", intimationIntroduction, setOf(FIDUCIARY_NAME, FIDUCIARY_ADDRESS)),
            TemplateString("$path.reportTitle", reportTitle),
            TemplateString("$path.reportIntroduction", reportIntroduction, setOf(FIDUCIARY_NAME, FIDUCIARY_ADDRESS, INTIMATED)),
            TemplateString("$path.extent", extent, setOf(AFFECTED)),
            TemplateString("$path.locationUnknown", locationUnknown),
            TemplateString("$path.findingsNone", findingsNone),
            TemplateString("$path.contact", contact, setOf(FIDUCIARY_NAME, CONTACT_EMAIL, CONTACT_PHONE)),
        ) + headings.strings("$path.headings") + timing.strings("$path.timing") + intimations.strings("$path.intimations") +
            codes.strings("$path.codes")
}

const val FIDUCIARY_NAME = "fiduciaryName"
const val FIDUCIARY_ADDRESS = "fiduciaryAddress"
const val CONTACT_EMAIL = "contactEmail"
const val CONTACT_PHONE = "contactPhone"
const val INTIMATED = "intimated"
const val AFFECTED = "affected"

/** One section of a notice as made: an optional heading, its paragraphs, then its list. */
data class BreachNoticeSection(
    val heading: String?,
    val paragraphs: List<String>,
    val items: List<String>,
)

/** A notice as made from a template, in one language: kept exactly so once sent. */
data class BreachNoticeDocument(
    val language: String,
    val templateVersion: Int,
    val drill: Boolean,
    val title: String,
    val sections: List<BreachNoticeSection>,
) {
    /** The whole notice as plain text, to copy into a form or an email: each section a block, each item a line of its own. */
    fun text(): String =
        (
            listOf(title) +
                sections.map { (listOfNotNull(it.heading) + it.paragraphs + it.items.map { item -> "- $item" }).joinToString("\n") }
        )
            .joinToString("\n\n")
}

/** A breach notice on a patient's privacy page: the notice in each language, and when the patient was added to its incident. */
data class PatientBreachNotice(
    val breachId: UUID,
    val addedAt: Instant,
    val notice: List<BreachNoticeDocument>,
)
