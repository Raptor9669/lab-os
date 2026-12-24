package com.labos.analytics.internal.db

import com.labos.analytics.internal.db.TurnaroundSql.authorises
import com.labos.analytics.internal.db.TurnaroundSql.column
import com.labos.analytics.internal.db.TurnaroundSql.minutes
import com.labos.analytics.internal.db.TurnaroundSql.plusHours
import com.labos.analytics.internal.db.TurnaroundSql.targetHours
import com.labos.analytics.internal.db.TurnaroundSql.within
import com.labos.analytics.internal.db.views.billing.Tables.RPT_COLLECTION
import com.labos.analytics.internal.db.views.catalog.Tables.RPT_TEST_VERSION
import com.labos.analytics.internal.db.views.orders.Tables.RPT_VISIT
import com.labos.analytics.internal.db.views.quality.Tables.RPT_QC_VIOLATION
import com.labos.analytics.internal.db.views.reporting.Tables.RPT_DELIVERY
import com.labos.analytics.internal.db.views.reporting.Tables.RPT_REPORT
import com.labos.analytics.internal.db.views.reporting.Tables.RPT_REPORT_VERSION
import com.labos.analytics.internal.db.views.results.Tables.RPT_CRITICAL_ALERT
import com.labos.analytics.internal.db.views.results.Tables.RPT_TEST_RESULT
import com.labos.analytics.internal.db.views.specimen.Tables.RPT_REJECTION
import com.labos.analytics.internal.domain.Collection
import com.labos.analytics.internal.domain.CriticalCalls
import com.labos.analytics.internal.domain.DailyRegistrations
import com.labos.analytics.internal.domain.MisPeriod
import com.labos.analytics.internal.domain.PatientTurnaround
import com.labos.analytics.internal.domain.PendingReports
import com.labos.analytics.internal.domain.Priority
import com.labos.analytics.internal.domain.QcViolations
import com.labos.analytics.internal.domain.Rejections
import com.labos.analytics.internal.domain.TestTurnaround
import com.labos.platform.SiteId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record8
import org.jooq.Table
import org.jooq.impl.DSL
import org.jooq.impl.SQLDataType
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Basic MIS (ADR-086), counted from the views the other modules publish of their own rows. Times are
 * in whole minutes, medians and 90th percentiles interpolated as PostgreSQL's percentile_cont does.
 */
@Repository
internal class MisRepository(
    private val dsl: DSLContext,
) {
    /** Visits registered at the site in the period, by day in India and priority, but not one whose every test was cancelled. */
    fun registrations(
        site: SiteId,
        period: MisPeriod,
    ): List<DailyRegistrations> {
        val day = DSL.field("({0} at time zone 'Asia/Kolkata')::date", SQLDataType.LOCALDATE, RPT_VISIT.REGISTERED_AT)
        val routine = DSL.count().filterWhere(RPT_VISIT.PRIORITY.eq(Priority.ROUTINE.code))
        val urgent = DSL.count().filterWhere(RPT_VISIT.PRIORITY.eq(Priority.URGENT.code))
        return dsl
            .select(day, routine, urgent)
            .from(RPT_VISIT)
            .where(RPT_VISIT.SITE_ID.eq(site.value))
            .and(within(RPT_VISIT.REGISTERED_AT, period))
            .and(RPT_VISIT.CANCELLED.isFalse)
            .groupBy(day)
            .orderBy(day)
            .fetch { DailyRegistrations(it[day], it[routine], it[urgent]) }
    }

    /** Money taken and refunded at the site in the period, by method. */
    fun collections(
        site: SiteId,
        period: MisPeriod,
    ): List<Collection> {
        val taken = DSL.sum(RPT_COLLECTION.TAKEN_PAISE)
        val refunded = DSL.sum(RPT_COLLECTION.REFUNDED_PAISE)
        return dsl
            .select(RPT_COLLECTION.METHOD, taken, refunded)
            .from(RPT_COLLECTION)
            .where(RPT_COLLECTION.SITE_ID.eq(site.value))
            .and(within(RPT_COLLECTION.AT, period))
            .groupBy(RPT_COLLECTION.METHOD)
            .orderBy(RPT_COLLECTION.METHOD)
            .fetch { Collection(it[RPT_COLLECTION.METHOD], it[taken].toLong(), it[refunded].toLong()) }
    }

    /** The site's reports not yet authorised, as they stand. */
    fun pendingReports(site: SiteId): PendingReports {
        val amending = RPT_REPORT.BEING_AMENDED.isTrue
        val awaitingResults = DSL.count().filterWhere(RPT_REPORT.STATUS.eq("draft").andNot(amending))
        val awaitingSignature = DSL.count().filterWhere(RPT_REPORT.STATUS.eq("ready").andNot(amending))
        val beingAmended = DSL.count().filterWhere(amending)
        val row =
            dsl
                .select(awaitingResults, awaitingSignature, beingAmended)
                .from(RPT_REPORT)
                .where(RPT_REPORT.SITE_ID.eq(site.value))
                .and(RPT_REPORT.STATUS.ne("authorised"))
                .fetchSingle()
        return PendingReports(row[awaitingResults], row[awaitingSignature], row[beingAmended])
    }

    /**
     * The turnaround of each test and priority, of the site's tests validated in the period and since
     * authorised: the first version of the visit's report signed at or after the test was validated.
     */
    fun turnaround(
        site: SiteId,
        period: MisPeriod,
    ): List<TestTurnaround> {
        val tests = validatedTests(site, period)
        val testId = column(tests, RPT_TEST_VERSION.TEST_ID)
        val priority = column(tests, RPT_VISIT.PRIORITY)
        val collected = column(tests, RPT_TEST_RESULT.COLLECTED_AT)
        val received = column(tests, RPT_TEST_RESULT.RECEIVED_AT)
        val authorised = column(tests, AUTHORISED_AT)
        val target = column(tests, TARGET_HOURS)
        val code = DSL.min(column(tests, RPT_TEST_VERSION.CODE))
        val name = DSL.max(column(tests, RPT_TEST_VERSION.NAME))
        val count = DSL.count()
        val withinTarget = DSL.count().filterWhere(authorised.le(plusHours(received, target)))
        val labMinutes = minutes(received, authorised)
        val medianLab = DSL.percentileCont(MEDIAN).withinGroupOrderBy(labMinutes)
        val p90Lab = DSL.percentileCont(P90).withinGroupOrderBy(labMinutes)
        val medianTransport = DSL.percentileCont(MEDIAN).withinGroupOrderBy(minutes(collected, received))
        return dsl
            .select(code, name, priority, count, withinTarget, medianLab, p90Lab, medianTransport)
            .from(tests)
            .where(authorised.isNotNull)
            .groupBy(testId, priority)
            .orderBy(code, priority)
            .fetch {
                TestTurnaround(
                    testCode = it[code],
                    testName = it[name],
                    priority = Priority.fromCode(it[priority]),
                    authorised = it[count],
                    withinTarget = it[withinTarget],
                    medianLabMinutes = whole(it[medianLab]),
                    p90LabMinutes = whole(it[p90Lab]),
                    medianTransportMinutes = whole(it[medianTransport]),
                )
            }
    }

    /** The site's tests validated in the period, each with when it was authorised, if it was, and its target in hours. */
    private fun validatedTests(
        site: SiteId,
        period: MisPeriod,
    ): Table<Record8<UUID, String, String, String, OffsetDateTime, OffsetDateTime, OffsetDateTime, Int>> =
        dsl
            .select(
                RPT_TEST_VERSION.TEST_ID,
                RPT_TEST_VERSION.CODE,
                RPT_TEST_VERSION.NAME,
                RPT_VISIT.PRIORITY,
                RPT_TEST_RESULT.COLLECTED_AT,
                RPT_TEST_RESULT.RECEIVED_AT,
                DSL
                    .select(DSL.min(RPT_REPORT_VERSION.SIGNED_AT))
                    .from(RPT_REPORT_VERSION)
                    .where(authorises())
                    .asField<OffsetDateTime>(AUTHORISED_AT.name),
                targetHours().`as`(TARGET_HOURS),
            ).from(RPT_TEST_RESULT)
            .join(RPT_VISIT)
            .on(RPT_VISIT.ID.eq(RPT_TEST_RESULT.VISIT_ID))
            .join(RPT_TEST_VERSION)
            .on(RPT_TEST_VERSION.ID.eq(RPT_TEST_RESULT.TEST_VERSION_ID))
            .where(RPT_TEST_RESULT.SITE_ID.eq(site.value))
            .and(RPT_TEST_RESULT.STATUS.eq("validated"))
            .and(within(RPT_TEST_RESULT.VALIDATED_AT, period))
            .asTable("tests")

    /**
     * Visits registered at the site in the period by priority, but not one whose every test was cancelled,
     * those whose report was sent, and the median minutes to the first sending.
     */
    fun patientTurnaround(
        site: SiteId,
        period: MisPeriod,
    ): List<PatientTurnaround> {
        val firstSent =
            DSL
                .select(DSL.min(RPT_DELIVERY.SENT_AT))
                .from(RPT_DELIVERY)
                .where(RPT_DELIVERY.VISIT_ID.eq(RPT_VISIT.ID))
                .and(RPT_DELIVERY.STATUS.eq("sent"))
                .asField<OffsetDateTime>("first_sent")
        val visits =
            dsl
                .select(RPT_VISIT.PRIORITY, RPT_VISIT.REGISTERED_AT, firstSent)
                .from(RPT_VISIT)
                .where(RPT_VISIT.SITE_ID.eq(site.value))
                .and(within(RPT_VISIT.REGISTERED_AT, period))
                .and(RPT_VISIT.CANCELLED.isFalse)
                .asTable("visits")
        val priority = column(visits, RPT_VISIT.PRIORITY)
        val sent = column(visits, firstSent)
        val registered = DSL.count()
        val delivered = DSL.count(sent)
        val median = DSL.percentileCont(MEDIAN).withinGroupOrderBy(minutes(column(visits, RPT_VISIT.REGISTERED_AT), sent))
        return dsl
            .select(priority, registered, delivered, median)
            .from(visits)
            .groupBy(priority)
            .orderBy(priority)
            .fetch { PatientTurnaround(Priority.fromCode(it[priority]), it[registered], it[delivered], it[median]?.let(::whole)) }
    }

    /** Samples rejected at the site in the period, by reason, the commonest first. */
    fun rejections(
        site: SiteId,
        period: MisPeriod,
    ): List<Rejections> {
        val count = DSL.count()
        return dsl
            .select(RPT_REJECTION.REASON, count)
            .from(RPT_REJECTION)
            .where(RPT_REJECTION.SITE_ID.eq(site.value))
            .and(within(RPT_REJECTION.REJECTED_AT, period))
            .groupBy(RPT_REJECTION.REASON)
            .orderBy(count.desc(), RPT_REJECTION.REASON)
            .fetch { Rejections(it[RPT_REJECTION.REASON], it[count]) }
    }

    /** Critical alerts opened at the site in the period, and how each was called, as they stand at [now]. */
    fun criticalCalls(
        site: SiteId,
        period: MisPeriod,
        now: Instant,
    ): CriticalCalls {
        val called = RPT_CRITICAL_ALERT.CLOSED_AS.eq("called")
        val opened = DSL.count()
        val inTime = DSL.count().filterWhere(called.and(RPT_CRITICAL_ALERT.CLOSED_AT.le(RPT_CRITICAL_ALERT.DUE_AT)))
        val late = DSL.count().filterWhere(called.and(RPT_CRITICAL_ALERT.CLOSED_AT.gt(RPT_CRITICAL_ALERT.DUE_AT)))
        val pastDue = DSL.count().filterWhere(RPT_CRITICAL_ALERT.CLOSED_AT.isNull.and(RPT_CRITICAL_ALERT.DUE_AT.lt(now.atUtc())))
        val row =
            dsl
                .select(opened, inTime, late, pastDue)
                .from(RPT_CRITICAL_ALERT)
                .where(RPT_CRITICAL_ALERT.SITE_ID.eq(site.value))
                .and(within(RPT_CRITICAL_ALERT.OPENED_AT, period))
                .fetchSingle()
        return CriticalCalls(row[opened], row[inTime], row[late], row[pastDue])
    }

    /** The lab's QC violations raised in the period, at every site, and how many are resolved. */
    fun qcViolations(period: MisPeriod): QcViolations {
        val raised = DSL.count()
        val resolved = DSL.count(RPT_QC_VIOLATION.RESOLVED_AT)
        val row =
            dsl
                .select(raised, resolved)
                .from(RPT_QC_VIOLATION)
                .where(within(RPT_QC_VIOLATION.RAISED_AT, period))
                .fetchSingle()
        return QcViolations(row[raised], row[resolved])
    }

    private companion object {
        /** When a test was authorised: the first version of its visit's report signed at or after it was validated. */
        val AUTHORISED_AT: Field<OffsetDateTime> = DSL.field(DSL.name("authorised_at"), SQLDataType.TIMESTAMPWITHTIMEZONE)
        val TARGET_HOURS: Field<Int> = DSL.field(DSL.name("target_hours"), SQLDataType.INTEGER)
        val MEDIAN = BigDecimal("0.5")
        val P90 = BigDecimal("0.9")

        fun whole(minutes: BigDecimal): Int = minutes.toDouble().roundToInt()
    }
}
