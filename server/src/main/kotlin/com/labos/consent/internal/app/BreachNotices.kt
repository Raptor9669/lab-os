package com.labos.consent.internal.app

import com.labos.consent.internal.domain.AFFECTED
import com.labos.consent.internal.domain.BoardTexts
import com.labos.consent.internal.domain.BreachIncident
import com.labos.consent.internal.domain.BreachNoticeDocument
import com.labos.consent.internal.domain.BreachNoticeSection
import com.labos.consent.internal.domain.BreachNoticeTemplate
import com.labos.consent.internal.domain.BreachReportIncomplete
import com.labos.consent.internal.domain.BreachTemplateKind
import com.labos.consent.internal.domain.BreachTemplateMissing
import com.labos.consent.internal.domain.CONTACT_EMAIL
import com.labos.consent.internal.domain.CONTACT_PHONE
import com.labos.consent.internal.domain.FIDUCIARY_ADDRESS
import com.labos.consent.internal.domain.FIDUCIARY_NAME
import com.labos.consent.internal.domain.INTIMATED
import com.labos.consent.internal.domain.IntimationTexts
import com.labos.consent.internal.domain.NoticeDetails
import com.labos.consent.internal.domain.PatientsTexts
import com.labos.consent.internal.domain.RecipientCounts
import com.labos.consent.internal.domain.TimingTexts
import com.labos.consent.internal.files.BreachNoticeTemplateFile
import com.labos.platform.IST
import org.springframework.core.io.ResourceLoader
import org.springframework.core.io.support.ResourcePatternUtils
import org.springframework.stereotype.Component
import java.time.Instant
import java.time.format.DateTimeFormatter

/**
 * The breach notice templates, read at start-up from `labos.consent.breach-notice-templates`; the
 * server doesn't start if one is invalid (REQ-CONS-009). There are none until counsel approves the
 * first, so a notice can't be made before then.
 */
@Component
internal class BreachNoticeTemplates(
    properties: ConsentProperties,
    resourceLoader: ResourceLoader,
) {
    private val all =
        BreachNoticeTemplateFile.readAll(
            ResourcePatternUtils.getResourcePatternResolver(resourceLoader).getResources(properties.breachNoticeTemplates).toList(),
        )

    /** The latest version of the patients' template. */
    @Suppress("UNCHECKED_CAST")
    val patients: BreachNoticeTemplate<PatientsTexts>?
        get() = all.lastOrNull { it.kind == BreachTemplateKind.PATIENTS } as BreachNoticeTemplate<PatientsTexts>?

    /** The latest version of the Board's template. */
    @Suppress("UNCHECKED_CAST")
    val board: BreachNoticeTemplate<BoardTexts>?
        get() = all.lastOrNull { it.kind == BreachTemplateKind.BOARD } as BreachNoticeTemplate<BoardTexts>?
}

/** How the patients the Board's report speaks of were told, and when (DPDP Rules 7(2)(b)(vi)). */
internal data class Intimations(
    val counts: RecipientCounts,
    val firstTold: Instant?,
    val lastTold: Instant?,
)

/**
 * Makes an incident's notices from the latest templates, its latest assessment and the lab's
 * details (ADR-034): the patients' in each language of its template, and the Board's intimation
 * and report in English. A drill's notices say so first.
 */
@Component
internal class BreachNoticeWriter(
    private val templates: BreachNoticeTemplates,
) {
    /** The patients' notice, in every language of the template. */
    fun patients(
        incident: BreachIncident,
        details: NoticeDetails,
    ): List<BreachNoticeDocument> {
        val template = templates.patients ?: throw BreachTemplateMissing()
        val asked = checkNotNull(incident.assessment) { "A notice needs an assessment" }.asked
        return template.texts.map { (language, texts) ->
            val codes = texts.codes
            val values = details.values()
            val sections =
                listOf(
                    BreachNoticeSection(null, listOf(fill(texts.introduction, values)), emptyList()),
                    BreachNoticeSection(
                        texts.happened,
                        listOf(
                            codes.of(asked.kind),
                            timing(texts.timing, incident, DAY),
                            fill(
                                texts.timing.aware,
                                mapOf(AWARE to DAY.format(incident.awareAt.atZone(IST))),
                            ),
                            texts.involved,
                        ),
                        asked.data.sorted().map(codes::of),
                    ),
                    list(texts.consequences.heading, texts.consequences.none, asked.consequences.sorted().map(codes::of)),
                    list(texts.measures.heading, texts.measures.none, asked.measures.sorted().map(codes::of)),
                    list(texts.steps.heading, texts.steps.none, asked.steps.sorted().map(codes::of)),
                    BreachNoticeSection(texts.contactHeading, listOf(fill(texts.contact, values)), emptyList()),
                )
            document(language, template.version, incident.drill, texts.drill, texts.title, sections)
        }
    }

    /** The Board's intimation, of DPDP Rules 7(2)(a). */
    fun boardIntimation(
        incident: BreachIncident,
        details: NoticeDetails,
    ): BreachNoticeDocument {
        val (template, texts) = board()
        val sections =
            listOf(BreachNoticeSection(null, listOf(fill(texts.intimationIntroduction, details.values())), emptyList())) +
                description(texts, incident) + contact(texts, details)
        return document(
            BreachNoticeTemplate.DEFAULT_LANGUAGE,
            template.version,
            incident.drill,
            texts.drill,
            texts.intimationTitle,
            sections,
        )
    }

    /** The Board's report, of DPDP Rules 7(2)(b), on the intimation sent at [intimatedAt]. */
    fun boardReport(
        incident: BreachIncident,
        details: NoticeDetails,
        intimatedAt: Instant,
        intimations: Intimations,
    ): BreachNoticeDocument {
        val (template, texts) = board()
        val asked = checkNotNull(incident.assessment) { "A notice needs an assessment" }.asked
        val facts = asked.facts ?: throw BreachReportIncomplete()
        val remedial = asked.remedial ?: throw BreachReportIncomplete()
        val headings = texts.headings
        val introduction = fill(texts.reportIntroduction, details.values() + (INTIMATED to MINUTE.format(intimatedAt.atZone(IST))))
        val sections =
            listOf(BreachNoticeSection(null, listOf(introduction), emptyList())) +
                description(texts, incident) +
                listOf(
                    BreachNoticeSection(headings.facts, listOf(facts.trim()), emptyList()),
                    BreachNoticeSection(
                        headings.mitigation,
                        listOfNotNull(asked.mitigation?.trim()),
                        asked.measures.sorted().map(texts.codes::of),
                    ),
                    BreachNoticeSection(headings.findings, listOf(asked.findings?.trim() ?: texts.findingsNone), emptyList()),
                    BreachNoticeSection(headings.remedial, listOf(remedial.trim()), emptyList()),
                    BreachNoticeSection(headings.intimations, intimations(texts.intimations, intimations), emptyList()),
                ) + contact(texts, details)
        return document(BreachNoticeTemplate.DEFAULT_LANGUAGE, template.version, incident.drill, texts.drill, texts.reportTitle, sections)
    }

    private fun board(): Pair<BreachNoticeTemplate<BoardTexts>, BoardTexts> {
        val template = templates.board ?: throw BreachTemplateMissing()
        return template to template.textIn(BreachNoticeTemplate.DEFAULT_LANGUAGE).second
    }

    /** What both notices to the Board describe: the nature, extent, timing, location and likely impact. */
    private fun description(
        texts: BoardTexts,
        incident: BreachIncident,
    ): List<BreachNoticeSection> {
        val asked = checkNotNull(incident.assessment) { "A notice needs an assessment" }.asked
        val headings = texts.headings
        val aware = fill(texts.timing.aware, mapOf(AWARE to MINUTE.format(incident.awareAt.atZone(IST))))
        return listOf(
            BreachNoticeSection(headings.nature, listOf(texts.codes.of(asked.kind), incident.description.trim()), emptyList()),
            BreachNoticeSection(
                headings.extent,
                listOf(fill(texts.extent, mapOf(AFFECTED to (asked.affectedEstimate ?: 0).toString()))),
                asked.data.sorted().map(texts.codes::of),
            ),
            BreachNoticeSection(headings.timing, listOf(timing(texts.timing, incident, MINUTE), aware), emptyList()),
            BreachNoticeSection(headings.location, listOf(incident.location?.trim() ?: texts.locationUnknown), emptyList()),
            BreachNoticeSection(headings.impact, listOfNotNull(asked.impact?.trim()), asked.consequences.sorted().map(texts.codes::of)),
        )
    }

    private fun contact(
        texts: BoardTexts,
        details: NoticeDetails,
    ): BreachNoticeSection = BreachNoticeSection(texts.headings.contact, listOf(fill(texts.contact, details.values())), emptyList())

    private fun intimations(
        texts: IntimationTexts,
        intimations: Intimations,
    ): List<String> {
        val counts = intimations.counts
        if (counts.total == 0) return listOf(texts.none)
        return buildList {
            if (counts.told > 0) {
                val first = DAY.format(checkNotNull(intimations.firstTold).atZone(IST))
                val last = DAY.format(checkNotNull(intimations.lastTold).atZone(IST))
                add(
                    fill(
                        texts.told,
                        mapOf(
                            IntimationTexts.TOLD to "${counts.told}",
                            IntimationTexts.FIRST to first,
                            IntimationTexts.LAST to last,
                        ),
                    ),
                )
            }
            if (counts.waiting > 0) add(fill(texts.waiting, mapOf(IntimationTexts.WAITING to "${counts.waiting}")))
            if (counts.unreachable > 0) add(fill(texts.unreachable, mapOf(IntimationTexts.UNREACHABLE to "${counts.unreachable}")))
            if (counts.held > 0) add(fill(texts.held, mapOf(IntimationTexts.HELD to "${counts.held}")))
        }
    }

    private fun timing(
        texts: TimingTexts,
        incident: BreachIncident,
        format: DateTimeFormatter,
    ): String {
        val from = incident.occurredFrom?.atZone(IST)
        val until = incident.occurredUntil?.atZone(IST)
        return when {
            from != null && until != null && from.toLocalDate() == until.toLocalDate() && format == DAY -> {
                fill(texts.on, mapOf(TimingTexts.FROM to format.format(from)))
            }

            from != null && until != null -> {
                fill(
                    texts.between,
                    mapOf(
                        TimingTexts.FROM to format.format(from),
                        TimingTexts.UNTIL to format.format(until),
                    ),
                )
            }

            from != null -> {
                fill(texts.since, mapOf(TimingTexts.FROM to format.format(from)))
            }

            until != null -> {
                fill(texts.before, mapOf(TimingTexts.UNTIL to format.format(until)))
            }

            else -> {
                texts.unknown
            }
        }
    }

    private fun list(
        heading: String,
        none: String,
        items: List<String>,
    ): BreachNoticeSection =
        if (items.isEmpty()) {
            BreachNoticeSection(
                heading,
                listOf(none),
                emptyList(),
            )
        } else {
            BreachNoticeSection(heading, emptyList(), items)
        }

    private fun document(
        language: String,
        version: Int,
        drill: Boolean,
        drillText: String,
        title: String,
        sections: List<BreachNoticeSection>,
    ): BreachNoticeDocument {
        val shown = if (drill) listOf(BreachNoticeSection(null, listOf(drillText), emptyList())) + sections else sections
        return BreachNoticeDocument(language, version, drill, clean(title), shown.map(::cleaned))
    }

    private fun cleaned(section: BreachNoticeSection): BreachNoticeSection =
        BreachNoticeSection(section.heading?.let(::clean), section.paragraphs.map(::clean), section.items.map(::clean))

    private fun NoticeDetails.values(): Map<String, String> =
        mapOf(
            FIDUCIARY_NAME to fiduciaryName,
            FIDUCIARY_ADDRESS to fiduciaryAddress,
            CONTACT_EMAIL to contactEmail,
            CONTACT_PHONE to contactPhone,
        )

    /** [text] with each placeholder replaced by its value, inserted as it is; templates are checked when read. */
    private fun fill(
        text: String,
        values: Map<String, String>,
    ): String = PLACEHOLDER.replace(text) { match -> values.getValue(match.groupValues[1]) }

    private fun clean(text: String): String = text.trim().replace(SPACES, " ")

    private companion object {
        val PLACEHOLDER = Regex("\\{([A-Za-z]+)}")
        val SPACES = Regex("\\s+")
        const val AWARE = TimingTexts.AWARE
        val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy")
        val MINUTE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm 'IST'")
    }
}
