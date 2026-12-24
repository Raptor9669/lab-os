package com.labos.reporting.internal.db

import com.labos.orders.VisitId
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.reporting.ReportId
import com.labos.reporting.internal.db.jooq.Tables.REPORT
import com.labos.reporting.internal.db.jooq.tables.records.ReportRecord
import com.labos.reporting.internal.domain.Amendment
import com.labos.reporting.internal.domain.Report
import com.labos.reporting.internal.domain.ReportProgress
import com.labos.reporting.internal.domain.ReportStatus
import com.labos.reporting.internal.domain.SignatoryComment
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant

/** The current lab's reports (ADR-046). Row-level security limits every query to that lab. */
@Repository
internal class ReportRepository(
    private val dsl: DSLContext,
) {
    /**
     * Starts [visit]'s report as a draft with none of its [tests] validated, [urgent] as the visit
     * is, unless it has one; whether it started one.
     */
    fun insertIfAbsent(
        id: ReportId,
        visit: VisitId,
        site: SiteId,
        tests: Int,
        urgent: Boolean,
        at: Instant,
    ): Boolean =
        dsl
            .insertInto(REPORT)
            .set(REPORT.ID, id.value)
            .set(REPORT.TENANT_ID, TenantContext.current().value)
            .set(REPORT.VISIT_ID, visit.value)
            .set(REPORT.SITE_ID, site.value)
            .set(REPORT.STATUS, ReportStatus.DRAFT.code)
            .set(REPORT.TESTS, tests)
            .set(REPORT.VALIDATED, 0)
            .set(REPORT.FLAGGED, 0)
            .set(REPORT.URGENT, urgent)
            .set(REPORT.CREATED_AT, at.atUtc())
            .set(REPORT.UPDATED_AT, at.atUtc())
            .set(REPORT.VERSION, 1)
            .onConflict(REPORT.TENANT_ID, REPORT.VISIT_ID)
            .doNothing()
            .execute() == 1

    /** [visit]'s report, locked until the transaction ends, so its progress moves one validation at a time. */
    fun lockByVisit(visit: VisitId): Report? =
        dsl
            .selectFrom(REPORT)
            .where(REPORT.VISIT_ID.eq(visit.value))
            .forUpdate()
            .fetchOne()
            ?.let(::toReport)

    fun find(id: ReportId): Report? = dsl.selectFrom(REPORT).where(REPORT.ID.eq(id.value)).fetchOne()?.let(::toReport)

    fun findAll(ids: Collection<ReportId>): List<Report> =
        dsl.selectFrom(REPORT).where(
            REPORT.ID.`in`(
                ids.map {
                    it.value
                },
            ),
        ).fetch(::toReport)

    fun findByVisit(visit: VisitId): Report? = dsl.selectFrom(REPORT).where(REPORT.VISIT_ID.eq(visit.value)).fetchOne()?.let(::toReport)

    /** Those of [visits] whose report waits for a signature, its first or an amendment's. */
    fun unsigned(visits: Collection<VisitId>): Set<VisitId> =
        dsl
            .select(REPORT.VISIT_ID)
            .from(REPORT)
            .where(REPORT.VISIT_ID.`in`(visits.map { it.value }))
            .and(REPORT.STATUS.`in`(ReportStatus.DRAFT.code, ReportStatus.READY.code))
            .fetchSet { VisitId(it.value1()) }

    /** Moves [id] on to [progress], if it is still at [expectedVersion]. */
    fun update(
        id: ReportId,
        progress: ReportProgress,
        readyAt: Instant?,
        at: Instant,
        expectedVersion: Int,
    ) {
        val updated =
            dsl
                .update(REPORT)
                .set(REPORT.STATUS, progress.status.code)
                .set(REPORT.TESTS, progress.tests)
                .set(REPORT.VALIDATED, progress.validated)
                .set(REPORT.FLAGGED, progress.flagged)
                .set(REPORT.READY_AT, readyAt?.atUtc())
                .set(REPORT.UPDATED_AT, at.atUtc())
                .set(REPORT.VERSION, expectedVersion + 1)
                .where(REPORT.ID.eq(id.value).and(REPORT.VERSION.eq(expectedVersion)))
                .execute()
        check(updated == 1) { "Report $id changed while it was locked" }
    }

    /** Marks [id] cancelled at [at], its visit having no test left, if it is still at [expectedVersion]. */
    fun cancel(
        id: ReportId,
        at: Instant,
        expectedVersion: Int,
    ) {
        val updated =
            dsl
                .update(REPORT)
                .set(REPORT.STATUS, ReportStatus.CANCELLED.code)
                .setNull(REPORT.READY_AT)
                .set(REPORT.UPDATED_AT, at.atUtc())
                .set(REPORT.VERSION, expectedVersion + 1)
                .where(REPORT.ID.eq(id.value).and(REPORT.VERSION.eq(expectedVersion)))
                .execute()
        check(updated == 1) { "Report $id changed while it was locked" }
    }

    /** [id], locked until the transaction ends, as signing it moves it on. */
    fun lock(id: ReportId): Report? = dsl.selectFrom(REPORT).where(REPORT.ID.eq(id.value)).forUpdate().fetchOne()?.let(::toReport)

    /**
     * Reopens signed [id] for [amendment] (ADR-073), at [progress] now that its reopened tests wait
     * again, if it is still at [expectedVersion].
     */
    fun startAmendment(
        id: ReportId,
        amendment: Amendment,
        progress: ReportProgress,
        readyAt: Instant?,
        expectedVersion: Int,
    ) {
        val updated =
            dsl
                .update(REPORT)
                .set(REPORT.STATUS, progress.status.code)
                .set(REPORT.TESTS, progress.tests)
                .set(REPORT.VALIDATED, progress.validated)
                .set(REPORT.FLAGGED, progress.flagged)
                .set(REPORT.READY_AT, readyAt?.atUtc())
                .setNull(REPORT.INTERIM_VERSION)
                .set(REPORT.AMENDS, amendment.replaces)
                .set(REPORT.AMENDMENT_REASON, amendment.reason)
                .set(REPORT.AMENDMENT_STARTED_AT, amendment.startedAt.atUtc())
                .set(REPORT.AMENDMENT_STARTED_BY, amendment.startedBy.value)
                .set(REPORT.UPDATED_AT, amendment.startedAt.atUtc())
                .set(REPORT.VERSION, expectedVersion + 1)
                .where(REPORT.ID.eq(id.value).and(REPORT.VERSION.eq(expectedVersion)))
                .execute()
        check(updated == 1) { "Report $id changed while it was locked" }
    }

    /** Marks [id] authorised at [at], its amendment, if any, done, if it is still at [expectedVersion]. */
    fun authorise(
        id: ReportId,
        at: Instant,
        expectedVersion: Int,
    ) {
        val updated =
            dsl
                .update(REPORT)
                .set(REPORT.STATUS, ReportStatus.AUTHORISED.code)
                .set(REPORT.AUTHORISED_AT, at.atUtc())
                .setNull(REPORT.INTERIM_VERSION)
                .setNull(REPORT.AMENDS)
                .setNull(REPORT.AMENDMENT_REASON)
                .setNull(REPORT.AMENDMENT_STARTED_AT)
                .setNull(REPORT.AMENDMENT_STARTED_BY)
                .set(REPORT.UPDATED_AT, at.atUtc())
                .set(REPORT.VERSION, expectedVersion + 1)
                .where(REPORT.ID.eq(id.value).and(REPORT.VERSION.eq(expectedVersion)))
                .execute()
        check(updated == 1) { "Report $id changed while it was locked" }
    }

    /**
     * Records [id]'s interim version [number], signed at [at], if it is still at [expectedVersion]: it
     * stays a draft, following its results, until its next version is signed (ADR-076). An amendment it
     * was signed for is done: the interim replaced the version being amended (ADR-141).
     */
    fun signInterim(
        id: ReportId,
        number: Int,
        at: Instant,
        expectedVersion: Int,
    ) {
        val updated =
            dsl
                .update(REPORT)
                .set(REPORT.INTERIM_VERSION, number)
                .set(REPORT.AUTHORISED_AT, at.atUtc())
                .setNull(REPORT.AMENDS)
                .setNull(REPORT.AMENDMENT_REASON)
                .setNull(REPORT.AMENDMENT_STARTED_AT)
                .setNull(REPORT.AMENDMENT_STARTED_BY)
                .set(REPORT.UPDATED_AT, at.atUtc())
                .set(REPORT.VERSION, expectedVersion + 1)
                .where(REPORT.ID.eq(id.value).and(REPORT.VERSION.eq(expectedVersion)))
                .execute()
        check(updated == 1) { "Report $id changed while it was locked" }
    }

    /**
     * Ends [id]'s amendment with nothing amended (ADR-141), if it is still at [expectedVersion]: its
     * signed version stands again, in full, or as [interim], the number of an interim version.
     */
    fun callOffAmendment(
        id: ReportId,
        interim: Int?,
        at: Instant,
        expectedVersion: Int,
    ) {
        val restored = dsl.update(REPORT).set(REPORT.INTERIM_VERSION, interim)
        if (interim == null) restored.set(REPORT.STATUS, ReportStatus.AUTHORISED.code)
        val updated =
            restored
                .setNull(REPORT.AMENDS)
                .setNull(REPORT.AMENDMENT_REASON)
                .setNull(REPORT.AMENDMENT_STARTED_AT)
                .setNull(REPORT.AMENDMENT_STARTED_BY)
                .set(REPORT.UPDATED_AT, at.atUtc())
                .set(REPORT.VERSION, expectedVersion + 1)
                .where(REPORT.ID.eq(id.value).and(REPORT.VERSION.eq(expectedVersion)))
                .execute()
        check(updated == 1) { "Report $id changed while it was locked" }
    }

    /** Takes [id], whose versions are voided, back to [progress] with nothing signed (ADR-141), if it is still at [expectedVersion]. */
    fun void(
        id: ReportId,
        progress: ReportProgress,
        readyAt: Instant?,
        at: Instant,
        expectedVersion: Int,
    ) {
        val updated =
            dsl
                .update(REPORT)
                .set(REPORT.STATUS, progress.status.code)
                .set(REPORT.TESTS, progress.tests)
                .set(REPORT.VALIDATED, progress.validated)
                .set(REPORT.FLAGGED, progress.flagged)
                .set(REPORT.READY_AT, readyAt?.atUtc())
                .setNull(REPORT.AUTHORISED_AT)
                .setNull(REPORT.COMMENT)
                .setNull(REPORT.COMMENTED_AT)
                .setNull(REPORT.COMMENTED_BY)
                .setNull(REPORT.INTERIM_VERSION)
                .setNull(REPORT.AMENDS)
                .setNull(REPORT.AMENDMENT_REASON)
                .setNull(REPORT.AMENDMENT_STARTED_AT)
                .setNull(REPORT.AMENDMENT_STARTED_BY)
                .set(REPORT.UPDATED_AT, at.atUtc())
                .set(REPORT.VERSION, expectedVersion + 1)
                .where(REPORT.ID.eq(id.value).and(REPORT.VERSION.eq(expectedVersion)))
                .execute()
        check(updated == 1) { "Report $id changed while it was locked" }
    }

    /**
     * Moves [id]'s row version on, if it is still at [expectedVersion], as a co-signature does (ADR-106): a
     * batch made before it stops.
     */
    fun touch(
        id: ReportId,
        expectedVersion: Int,
    ) {
        val updated =
            dsl
                .update(REPORT)
                .set(REPORT.VERSION, expectedVersion + 1)
                .where(REPORT.ID.eq(id.value).and(REPORT.VERSION.eq(expectedVersion)))
                .execute()
        check(updated == 1) { "Report $id changed while it was locked" }
    }

    /** Keeps [comment] on [id], or none, at [at], if it is still at [expectedVersion]: a batch made before it stops (ADR-157). */
    fun comment(
        id: ReportId,
        comment: SignatoryComment?,
        at: Instant,
        expectedVersion: Int,
    ) {
        val updated =
            dsl
                .update(REPORT)
                .set(REPORT.COMMENT, comment?.text)
                .set(REPORT.COMMENTED_AT, comment?.at?.atUtc())
                .set(REPORT.COMMENTED_BY, comment?.by?.value)
                .set(REPORT.UPDATED_AT, at.atUtc())
                .set(REPORT.VERSION, expectedVersion + 1)
                .where(REPORT.ID.eq(id.value).and(REPORT.VERSION.eq(expectedVersion)))
                .execute()
        check(updated == 1) { "Report $id changed while it was locked" }
    }

    /**
     * Moves [id]'s row version on as its visit goes to another patient (ADR-141), if it is still at
     * [expectedVersion]: a batch made before it stops, and a comment written of the patient before goes (ADR-157).
     */
    fun visitMoved(
        id: ReportId,
        expectedVersion: Int,
    ) {
        val updated =
            dsl
                .update(REPORT)
                .setNull(REPORT.COMMENT)
                .setNull(REPORT.COMMENTED_AT)
                .setNull(REPORT.COMMENTED_BY)
                .set(REPORT.VERSION, expectedVersion + 1)
                .where(REPORT.ID.eq(id.value).and(REPORT.VERSION.eq(expectedVersion)))
                .execute()
        check(updated == 1) { "Report $id changed while it was locked" }
    }

    /** The reports in [statuses] at [sites]: those of urgent visits first, then the longest waiting, at most [limit]. */
    fun withStatus(
        statuses: Collection<ReportStatus>,
        sites: Collection<SiteId>,
        limit: Int,
    ): List<Report> =
        dsl
            .selectFrom(REPORT)
            .where(REPORT.STATUS.`in`(statuses.map { it.code }))
            .and(REPORT.SITE_ID.`in`(sites.map { it.value }))
            .orderBy(REPORT.URGENT.desc(), REPORT.UPDATED_AT, REPORT.ID)
            .limit(limit)
            .fetch(::toReport)

    private fun toReport(record: ReportRecord): Report =
        Report(
            id = ReportId(record.id),
            visitId = VisitId(record.visitId),
            siteId = SiteId(record.siteId),
            status = ReportStatus.fromCode(record.status),
            progress = ReportProgress(record.tests, record.validated, record.flagged),
            readyAt = record.readyAt?.toInstant(),
            authorisedAt = record.authorisedAt?.toInstant(),
            createdAt = record.createdAt.toInstant(),
            updatedAt = record.updatedAt.toInstant(),
            version = record.version,
            amendment =
                record.amends?.let { replaces ->
                    Amendment(
                        replaces = replaces,
                        reason = checkNotNull(record.amendmentReason),
                        startedAt = checkNotNull(record.amendmentStartedAt).toInstant(),
                        startedBy = UserId(checkNotNull(record.amendmentStartedBy)),
                    )
                },
            interimVersion = record.interimVersion,
            comment =
                record.comment?.let {
                    SignatoryComment(it, checkNotNull(record.commentedAt).toInstant(), UserId(checkNotNull(record.commentedBy)))
                },
        )
}
