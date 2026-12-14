package com.labos.consent.internal.db

import com.labos.consent.internal.db.jooq.Tables.BREACH_ASSESSMENT
import com.labos.consent.internal.db.jooq.Tables.BREACH_EVENT
import com.labos.consent.internal.db.jooq.Tables.BREACH_INCIDENT
import com.labos.consent.internal.db.jooq.Tables.BREACH_RECIPIENT
import com.labos.consent.internal.db.jooq.tables.records.BreachAssessmentRecord
import com.labos.consent.internal.db.jooq.tables.records.BreachIncidentRecord
import com.labos.consent.internal.domain.AssessmentAsked
import com.labos.consent.internal.domain.BoardExtension
import com.labos.consent.internal.domain.BreachAssessment
import com.labos.consent.internal.domain.BreachClosure
import com.labos.consent.internal.domain.BreachConsequence
import com.labos.consent.internal.domain.BreachData
import com.labos.consent.internal.domain.BreachEvent
import com.labos.consent.internal.domain.BreachEventKind
import com.labos.consent.internal.domain.BreachIncident
import com.labos.consent.internal.domain.BreachKind
import com.labos.consent.internal.domain.BreachMeasure
import com.labos.consent.internal.domain.BreachNoticeDocument
import com.labos.consent.internal.domain.BreachStep
import com.labos.consent.internal.domain.Notified
import com.labos.consent.internal.domain.Obligation
import com.labos.consent.internal.domain.PatientBreachNotice
import com.labos.consent.internal.domain.RecipientCounts
import com.labos.consent.internal.domain.RecipientStatus
import com.labos.identity.PatientId
import com.labos.integration.MessageId
import com.labos.platform.Ids
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/**
 * The current lab's breach register: its incidents, their assessments, timelines and patients
 * (ADR-034). Row-level security limits every query to that lab.
 */
@Repository
internal class BreachRepository(
    private val dsl: DSLContext,
) {
    fun insert(incident: BreachIncident) {
        dsl
            .insertInto(BREACH_INCIDENT)
            .set(BREACH_INCIDENT.ID, incident.id)
            .set(BREACH_INCIDENT.TENANT_ID, TenantContext.current().value)
            .set(BREACH_INCIDENT.DRILL, incident.drill)
            .set(BREACH_INCIDENT.SUMMARY, incident.summary)
            .set(BREACH_INCIDENT.DESCRIPTION, incident.description)
            .set(BREACH_INCIDENT.LOCATION, incident.location)
            .set(BREACH_INCIDENT.OCCURRED_FROM, incident.occurredFrom?.atUtc())
            .set(BREACH_INCIDENT.OCCURRED_UNTIL, incident.occurredUntil?.atUtc())
            .set(BREACH_INCIDENT.AWARE_AT, incident.awareAt.atUtc())
            .set(BREACH_INCIDENT.REPORTED_AT, incident.reportedAt.atUtc())
            .set(BREACH_INCIDENT.REPORTED_BY, incident.reportedBy)
            .set(BREACH_INCIDENT.RETENTION_CLASS, RETENTION_CLASS)
            .execute()
    }

    fun find(id: UUID): BreachIncident? = dsl.selectFrom(BREACH_INCIDENT).where(BREACH_INCIDENT.ID.eq(id)).fetchOne()?.let(::toIncident)

    /** Incident [id], locked until the transaction ends, so two changes to it go one after the other. */
    fun findForUpdate(id: UUID): BreachIncident? =
        dsl
            .selectFrom(BREACH_INCIDENT)
            .where(BREACH_INCIDENT.ID.eq(id))
            .forUpdate()
            .fetchOne()
            ?.let(::toIncident)

    /** The open incidents, the one the lab became aware of first at the top. */
    fun open(): List<BreachIncident> =
        list(BREACH_INCIDENT.CLOSED_AT.isNull) { orderBy(BREACH_INCIDENT.AWARE_AT, BREACH_INCIDENT.ID) }

    /** The [limit] incidents closed last, latest first. */
    fun closed(limit: Int): List<BreachIncident> =
        list(BREACH_INCIDENT.CLOSED_AT.isNotNull) { orderBy(BREACH_INCIDENT.CLOSED_AT.desc(), BREACH_INCIDENT.ID.desc()).limit(limit) }

    private fun list(
        condition: Condition,
        order: org.jooq.SelectConditionStep<BreachIncidentRecord>.() -> org.jooq.ResultQuery<BreachIncidentRecord>,
    ): List<BreachIncident> {
        val records = dsl.selectFrom(BREACH_INCIDENT).where(condition).order().fetch()
        val assessments = latestAssessments(records.map { it.id })
        return records.map { toIncident(it, assessments[it.id]) }
    }

    fun insertAssessment(
        breachId: UUID,
        assessment: BreachAssessment,
    ) {
        val asked = assessment.asked
        dsl
            .insertInto(BREACH_ASSESSMENT)
            .set(BREACH_ASSESSMENT.ID, Ids.new())
            .set(BREACH_ASSESSMENT.TENANT_ID, TenantContext.current().value)
            .set(BREACH_ASSESSMENT.BREACH_ID, breachId)
            .set(BREACH_ASSESSMENT.VERSION, assessment.version)
            .set(BREACH_ASSESSMENT.ASSESSED_AT, assessment.assessedAt.atUtc())
            .set(BREACH_ASSESSMENT.ASSESSED_BY, assessment.assessedBy)
            .set(BREACH_ASSESSMENT.PERSONAL_DATA, asked.personalData)
            .set(BREACH_ASSESSMENT.CERT_IN, asked.certIn)
            .set(BREACH_ASSESSMENT.KIND, asked.kind.code)
            .set(BREACH_ASSESSMENT.DATA, asked.data.sorted().map { it.code }.toTypedArray())
            .set(BREACH_ASSESSMENT.AFFECTED_ESTIMATE, asked.affectedEstimate)
            .set(BREACH_ASSESSMENT.CONSEQUENCES, asked.consequences.sorted().map { it.code }.toTypedArray())
            .set(BREACH_ASSESSMENT.MEASURES, asked.measures.sorted().map { it.code }.toTypedArray())
            .set(BREACH_ASSESSMENT.STEPS, asked.steps.sorted().map { it.code }.toTypedArray())
            .set(BREACH_ASSESSMENT.IMPACT, asked.impact?.trim())
            .set(BREACH_ASSESSMENT.MITIGATION, asked.mitigation?.trim())
            .set(BREACH_ASSESSMENT.FACTS, asked.facts?.trim())
            .set(BREACH_ASSESSMENT.FINDINGS, asked.findings?.trim())
            .set(BREACH_ASSESSMENT.REMEDIAL, asked.remedial?.trim())
            .set(BREACH_ASSESSMENT.RETENTION_CLASS, RETENTION_CLASS)
            .execute()
        dsl
            .update(BREACH_INCIDENT)
            .set(BREACH_INCIDENT.ASSESSMENT_VERSION, assessment.version)
            .where(BREACH_INCIDENT.ID.eq(breachId))
            .execute()
    }

    /** Records [obligation] as done at [at], with the reference given back and, for the Board, the notice as sent. */
    fun recordNotified(
        id: UUID,
        obligation: Obligation,
        notified: Notified,
        notice: BreachNoticeDocument?,
    ) {
        val update = dsl.update(BREACH_INCIDENT)
        val step =
            when (obligation) {
                Obligation.CERT_IN -> {
                    update
                        .set(BREACH_INCIDENT.CERT_IN_REPORTED_AT, notified.at.atUtc())
                        .set(BREACH_INCIDENT.CERT_IN_REFERENCE, notified.reference)
                }

                Obligation.BOARD_INTIMATION -> {
                    update
                        .set(BREACH_INCIDENT.BOARD_INTIMATED_AT, notified.at.atUtc())
                        .set(BREACH_INCIDENT.BOARD_INTIMATION_REFERENCE, notified.reference)
                        .set(BREACH_INCIDENT.BOARD_INTIMATION, BreachJson.write(checkNotNull(notice)))
                }

                Obligation.BOARD_REPORT -> {
                    update
                        .set(BREACH_INCIDENT.BOARD_REPORTED_AT, notified.at.atUtc())
                        .set(BREACH_INCIDENT.BOARD_REPORT_REFERENCE, notified.reference)
                        .set(BREACH_INCIDENT.BOARD_REPORT, BreachJson.write(checkNotNull(notice)))
                }

                Obligation.PATIENTS -> {
                    error("Patients are told by adding them")
                }
            }
        step.where(BREACH_INCIDENT.ID.eq(id)).execute()
    }

    fun extendBoardReport(
        id: UUID,
        extension: BoardExtension,
    ) {
        dsl
            .update(BREACH_INCIDENT)
            .set(BREACH_INCIDENT.BOARD_EXTENDED_UNTIL, extension.until.atUtc())
            .set(BREACH_INCIDENT.BOARD_EXTENSION_REFERENCE, extension.reference)
            .where(BREACH_INCIDENT.ID.eq(id))
            .execute()
    }

    /** Fixes the patients' notice, in each language, as the first patients are added at [at]. */
    fun fixPatientNotice(
        id: UUID,
        notice: List<BreachNoticeDocument>,
        at: Instant,
    ) {
        dsl
            .update(BREACH_INCIDENT)
            .set(BREACH_INCIDENT.PATIENT_NOTICE, BreachJson.writeAll(notice))
            .set(BREACH_INCIDENT.PATIENTS_FIRST_ADDED_AT, at.atUtc())
            .where(BREACH_INCIDENT.ID.eq(id))
            .execute()
    }

    /** The patients' notice as fixed, in each language; null before the first patients were added. */
    fun patientNotice(id: UUID): List<BreachNoticeDocument>? =
        dsl
            .select(BREACH_INCIDENT.PATIENT_NOTICE)
            .from(BREACH_INCIDENT)
            .where(BREACH_INCIDENT.ID.eq(id))
            .fetchOne(BREACH_INCIDENT.PATIENT_NOTICE)
            ?.let(BreachJson::readAll)

    /** The Board's [obligation] notice as it was sent; null before then. */
    fun boardNotice(
        id: UUID,
        obligation: Obligation,
    ): BreachNoticeDocument? {
        val field = if (obligation == Obligation.BOARD_INTIMATION) BREACH_INCIDENT.BOARD_INTIMATION else BREACH_INCIDENT.BOARD_REPORT
        return dsl.select(field).from(BREACH_INCIDENT).where(BREACH_INCIDENT.ID.eq(id)).fetchOne(field)?.let(BreachJson::read)
    }

    fun close(
        id: UUID,
        closure: BreachClosure,
    ) {
        dsl
            .update(BREACH_INCIDENT)
            .set(BREACH_INCIDENT.LESSONS, closure.lessons)
            .set(BREACH_INCIDENT.CLOSED_AT, closure.closedAt.atUtc())
            .set(BREACH_INCIDENT.CLOSED_BY, closure.closedBy)
            .where(BREACH_INCIDENT.ID.eq(id))
            .execute()
    }

    fun insertEvent(
        breachId: UUID,
        event: BreachEvent,
    ) {
        dsl
            .insertInto(BREACH_EVENT)
            .set(BREACH_EVENT.ID, event.id)
            .set(BREACH_EVENT.TENANT_ID, TenantContext.current().value)
            .set(BREACH_EVENT.BREACH_ID, breachId)
            .set(BREACH_EVENT.AT, event.at.atUtc())
            .set(BREACH_EVENT.ACTOR, event.actor)
            .set(BREACH_EVENT.KIND, event.kind.code)
            .set(BREACH_EVENT.NOTE, event.note)
            .set(BREACH_EVENT.VERSION, event.version)
            .set(BREACH_EVENT.REFERENCE, event.reference)
            .set(BREACH_EVENT.COUNT, event.count)
            .set(BREACH_EVENT.UNTIL, event.until?.atUtc())
            .set(BREACH_EVENT.RETENTION_CLASS, RETENTION_CLASS)
            .execute()
    }

    /** Incident [breachId]'s timeline, in the order it happened. */
    fun events(breachId: UUID): List<BreachEvent> =
        dsl
            .selectFrom(BREACH_EVENT)
            .where(BREACH_EVENT.BREACH_ID.eq(breachId))
            .orderBy(BREACH_EVENT.AT, BREACH_EVENT.ID)
            .fetch {
                BreachEvent(
                    id = it.id,
                    at = it.at.toInstant(),
                    actor = it.actor,
                    kind = BreachEventKind.fromCode(it.kind),
                    note = it.note,
                    version = it.version,
                    reference = it.reference,
                    count = it.count,
                    until = it.until?.toInstant(),
                )
            }

    private fun latestAssessments(breachIds: Collection<UUID>): Map<UUID, BreachAssessment> =
        if (breachIds.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .selectFrom(BREACH_ASSESSMENT)
                .where(
                    BREACH_ASSESSMENT.BREACH_ID.`in`(breachIds),
                    DSL.row(BREACH_ASSESSMENT.BREACH_ID, BREACH_ASSESSMENT.VERSION).`in`(
                        DSL
                            .select(BREACH_INCIDENT.ID, BREACH_INCIDENT.ASSESSMENT_VERSION)
                            .from(BREACH_INCIDENT)
                            .where(BREACH_INCIDENT.ID.`in`(breachIds)),
                    ),
                ).fetch()
                .associate { it.breachId to it.toAssessment() }
        }

    private fun toIncident(record: BreachIncidentRecord): BreachIncident =
        toIncident(
            record,
            latestAssessments(listOf(record.id))[record.id],
        )

    private fun toIncident(
        record: BreachIncidentRecord,
        assessment: BreachAssessment?,
    ): BreachIncident =
        BreachIncident(
            id = record.id,
            drill = record.drill,
            summary = record.summary,
            description = record.description,
            location = record.location,
            occurredFrom = record.occurredFrom?.toInstant(),
            occurredUntil = record.occurredUntil?.toInstant(),
            awareAt = record.awareAt.toInstant(),
            reportedAt = record.reportedAt.toInstant(),
            reportedBy = record.reportedBy,
            assessment = assessment,
            certIn = record.certInReportedAt?.let { Notified(it.toInstant(), record.certInReference) },
            boardIntimation = record.boardIntimatedAt?.let { Notified(it.toInstant(), record.boardIntimationReference) },
            boardExtension =
                record.boardExtendedUntil?.let { BoardExtension(it.toInstant(), checkNotNull(record.boardExtensionReference)) },
            boardReport = record.boardReportedAt?.let { Notified(it.toInstant(), record.boardReportReference) },
            patientNoticeFixed = record.patientsFirstAddedAt?.toInstant(),
            closure =
                record.closedAt?.let {
                    BreachClosure(checkNotNull(record.lessons), it.toInstant(), checkNotNull(record.closedBy))
                },
        )

    private fun BreachAssessmentRecord.toAssessment(): BreachAssessment =
        BreachAssessment(
            version = version,
            assessedAt = assessedAt.toInstant(),
            assessedBy = assessedBy,
            asked =
                AssessmentAsked(
                    personalData = personalData,
                    certIn = certIn,
                    kind = BreachKind.fromCode(kind),
                    data = data.map { BreachData.fromCode(checkNotNull(it)) }.toSet(),
                    affectedEstimate = affectedEstimate,
                    consequences = consequences.map { BreachConsequence.fromCode(checkNotNull(it)) }.toSet(),
                    measures = measures.map { BreachMeasure.fromCode(checkNotNull(it)) }.toSet(),
                    steps = steps.map { BreachStep.fromCode(checkNotNull(it)) }.toSet(),
                    impact = impact,
                    mitigation = mitigation,
                    facts = facts,
                    findings = findings,
                    remedial = remedial,
                ),
        )

    companion object {
        const val RETENTION_CLASS = "consent.breach-incident"
    }
}
