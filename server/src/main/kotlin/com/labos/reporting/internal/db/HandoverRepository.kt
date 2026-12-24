package com.labos.reporting.internal.db

import com.labos.identity.PatientId
import com.labos.identity.PractitionerId
import com.labos.orders.VisitId
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.db.jooq.Tables.HANDOVER
import com.labos.reporting.internal.db.jooq.Tables.REPORT
import com.labos.reporting.internal.db.jooq.Tables.REPORT_VERSION
import com.labos.reporting.internal.db.jooq.tables.records.HandoverRecord
import com.labos.reporting.internal.domain.Handover
import com.labos.reporting.internal.domain.HandoverCause
import com.labos.reporting.internal.domain.HandoverClosing
import com.labos.reporting.internal.domain.HandoverWaiting
import com.labos.reporting.internal.domain.OpenHandover
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** Who still has to get each of the current lab's signed versions (ADR-142). */
@Repository
internal class HandoverRepository(
    private val dsl: DSLContext,
) {
    /** Opens [handover]; false when that person has one for its version already. */
    fun insert(handover: Handover): Boolean =
        dsl
            .insertInto(HANDOVER)
            .set(HANDOVER.ID, handover.id)
            .set(HANDOVER.TENANT_ID, TenantContext.current().value)
            .set(HANDOVER.REPORT_ID, handover.reportId.value)
            .set(HANDOVER.VERSION_ID, handover.versionId.value)
            .set(HANDOVER.SITE_ID, handover.siteId.value)
            .set(HANDOVER.PATIENT_ID, handover.patientId.value)
            .set(HANDOVER.PRACTITIONER_ID, handover.practitionerId?.value)
            .set(HANDOVER.CAUSE, handover.cause.code)
            .set(HANDOVER.WAITING, handover.waiting.code)
            .set(HANDOVER.WAITING_SINCE, handover.openedAt.atUtc())
            .set(HANDOVER.OPENED_AT, handover.openedAt.atUtc())
            .onConflictDoNothing()
            .execute() == 1

    fun lock(id: UUID): Handover? =
        dsl
            .selectFrom(HANDOVER)
            .where(HANDOVER.ID.eq(id))
            .forUpdate()
            .fetchOne()
            ?.let(::toHandover)

    /** Everyone's handover of [version], open or closed, locked until the transaction ends; not those of its voiding. */
    fun lockOf(version: ReportVersionId): List<Handover> =
        dsl
            .selectFrom(HANDOVER)
            .where(HANDOVER.VERSION_ID.eq(version.value), HANDOVER.CAUSE.ne(HandoverCause.VOIDED.code))
            .orderBy(HANDOVER.ID)
            .forUpdate()
            .fetch(::toHandover)

    /** The doctors staff gave a version of [report] to on paper or told of one, whom no link names; not of a voiding. */
    fun doctorsTold(report: ReportId): Set<PractitionerId> =
        dsl
            .selectDistinct(HANDOVER.PRACTITIONER_ID)
            .from(HANDOVER)
            .where(HANDOVER.REPORT_ID.eq(report.value), HANDOVER.PRACTITIONER_ID.isNotNull, HANDOVER.CLOSED_BY.isNotNull)
            .and(HANDOVER.CAUSE.ne(HandoverCause.VOIDED.code))
            .fetchSet { PractitionerId(it.value1()) }

    /** Notes from [at] what [ids] wait for; one that had closed is open again. */
    fun waitFor(
        ids: Collection<UUID>,
        waiting: HandoverWaiting,
        at: Instant,
    ) {
        dsl
            .update(HANDOVER)
            .set(HANDOVER.WAITING, waiting.code)
            .set(HANDOVER.WAITING_SINCE, at.atUtc())
            .setNull(HANDOVER.CLOSED_AT)
            .setNull(HANDOVER.CLOSED_AS)
            .where(HANDOVER.ID.`in`(ids))
            .execute()
    }

    fun close(
        id: UUID,
        closing: HandoverClosing,
        at: Instant,
        by: UserId? = null,
        note: String? = null,
    ) {
        dsl
            .update(HANDOVER)
            .set(HANDOVER.CLOSED_AT, at.atUtc())
            .set(HANDOVER.CLOSED_AS, closing.code)
            .set(HANDOVER.CLOSED_BY, by?.value)
            .set(HANDOVER.NOTE, note)
            .where(HANDOVER.ID.eq(id), HANDOVER.CLOSED_AT.isNull)
            .execute()
    }

    /** Closes [report]'s open handovers of versions other than [version], which takes their place; not those of a voiding. */
    fun replace(
        report: ReportId,
        version: ReportVersionId?,
        at: Instant,
    ) {
        dsl
            .update(HANDOVER)
            .set(HANDOVER.CLOSED_AT, at.atUtc())
            .set(HANDOVER.CLOSED_AS, HandoverClosing.REPLACED.code)
            .where(HANDOVER.REPORT_ID.eq(report.value), HANDOVER.CLOSED_AT.isNull, HANDOVER.CAUSE.ne(HandoverCause.VOIDED.code))
            .and(version?.let { HANDOVER.VERSION_ID.ne(it.value) } ?: DSL.noCondition())
            .execute()
    }

    /**
     * Those open at [sites], the longest first, at most [limit]. A message on its way since after [sendingBefore]
     * isn't late yet, and a report being amended waits for its next version, so neither is listed.
     */
    fun openAt(
        sites: Collection<SiteId>,
        sendingBefore: Instant,
        limit: Int,
    ): List<OpenHandover> =
        open(
            DSL.and(
                HANDOVER.SITE_ID.`in`(sites.map { it.value }),
                HANDOVER.WAITING.ne(HandoverWaiting.SENDING.code).or(HANDOVER.WAITING_SINCE.lt(sendingBefore.atUtc())),
                REPORT.AMENDS.isNull.or(HANDOVER.CAUSE.eq(HandoverCause.VOIDED.code)),
            ),
            limit,
        )

    /** [report]'s open ones, the longest first. */
    fun openOf(report: ReportId): List<OpenHandover> = open(HANDOVER.REPORT_ID.eq(report.value), MAX_PER_REPORT)

    /** The reports whose patient waits for [waiting] since after [since], [patient]'s only when given. */
    fun reportsWaiting(
        waiting: HandoverWaiting,
        since: Instant,
        patient: PatientId? = null,
    ): List<ReportId> =
        dsl
            .selectDistinct(HANDOVER.REPORT_ID)
            .from(HANDOVER)
            .where(HANDOVER.CLOSED_AT.isNull, HANDOVER.WAITING.eq(waiting.code), HANDOVER.OPENED_AT.ge(since.atUtc()))
            .and(patient?.let { HANDOVER.PATIENT_ID.eq(it.value) } ?: DSL.noCondition())
            .orderBy(HANDOVER.REPORT_ID)
            .fetch { ReportId(it.value1()) }

    private fun open(
        which: Condition,
        limit: Int,
    ): List<OpenHandover> =
        dsl
            .select(HANDOVER, REPORT.VISIT_ID, REPORT_VERSION.NUMBER, REPORT_VERSION.SIGNED_AT)
            .from(HANDOVER)
            .join(REPORT)
            .on(REPORT.ID.eq(HANDOVER.REPORT_ID))
            .join(REPORT_VERSION)
            .on(REPORT_VERSION.ID.eq(HANDOVER.VERSION_ID))
            .where(HANDOVER.CLOSED_AT.isNull, which)
            .orderBy(HANDOVER.OPENED_AT, HANDOVER.ID)
            .limit(limit)
            .fetch { OpenHandover(toHandover(it.value1()), VisitId(it.value2()), it.value3(), it.value4().toInstant()) }

    private fun toHandover(record: HandoverRecord): Handover =
        Handover(
            id = record.id,
            reportId = ReportId(record.reportId),
            versionId = ReportVersionId(record.versionId),
            siteId = SiteId(record.siteId),
            patientId = PatientId(record.patientId),
            practitionerId = record.practitionerId?.let(::PractitionerId),
            cause = HandoverCause.fromCode(record.cause),
            waiting = HandoverWaiting.fromCode(record.waiting),
            openedAt = record.openedAt.toInstant(),
            closedAs = record.closedAs?.let(HandoverClosing::fromCode),
        )

    private companion object {
        /** More than a report's patient and doctors can have open at once. */
        const val MAX_PER_REPORT = 50
    }
}
