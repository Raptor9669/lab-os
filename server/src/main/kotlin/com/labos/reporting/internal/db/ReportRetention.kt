package com.labos.reporting.internal.db

import com.labos.orders.VisitId
import com.labos.orders.Visits
import com.labos.platform.KeptReports
import com.labos.platform.RetainedRecord
import com.labos.platform.RetentionSource
import com.labos.platform.StoredFile
import com.labos.platform.atUtc
import com.labos.reporting.internal.db.jooq.Tables.CO_SIGNATURE
import com.labos.reporting.internal.db.jooq.Tables.CO_SIGNING
import com.labos.reporting.internal.db.jooq.Tables.DELIVERY
import com.labos.reporting.internal.db.jooq.Tables.DELIVERY_CODE
import com.labos.reporting.internal.db.jooq.Tables.HANDOVER
import com.labos.reporting.internal.db.jooq.Tables.OUTDATED_VERSION
import com.labos.reporting.internal.db.jooq.Tables.REPORT
import com.labos.reporting.internal.db.jooq.Tables.REPORT_PRINT
import com.labos.reporting.internal.db.jooq.Tables.REPORT_VERSION
import com.labos.reporting.internal.db.jooq.Tables.REPORT_VERSION_MODEL
import com.labos.reporting.internal.db.jooq.Tables.SIGN_BATCH_ITEM
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/**
 * Reports past their period (ADR-115): every version signed before it, with its PDF, deliveries,
 * prints and signing records. An amendment starts the whole report's period again.
 */
@Repository
internal class ReportRetention(
    private val dsl: DSLContext,
    private val visits: Visits,
) : RetentionSource,
    KeptReports {
    override val kind = "reporting.reports"
    override val scheduleKey = "reports"

    override fun pastPeriod(
        before: Instant,
        after: UUID?,
        limit: Int,
    ): List<RetainedRecord> {
        val at = before.atUtc()
        val found =
            dsl
                .select(REPORT.ID, REPORT.VISIT_ID)
                .from(REPORT)
                .where(REPORT.UPDATED_AT.lt(at))
                .and(after?.let(REPORT.ID::gt) ?: DSL.noCondition())
                .andNotExists(
                    dsl
                        .selectOne()
                        .from(REPORT_VERSION)
                        .where(REPORT_VERSION.REPORT_ID.eq(REPORT.ID))
                        // Write-once storage holds the PDF until then, whatever the schedule says today.
                        .and(REPORT_VERSION.SIGNED_AT.ge(at).or(REPORT_VERSION.RETAIN_UNTIL.gt(DSL.currentOffsetDateTime()))),
                ).orderBy(REPORT.ID)
                .limit(limit)
                .fetch()
        val patients = visits.find(found.map { VisitId(it.value2()) }.toSet())
        return found.map { RetainedRecord(it.value1(), patients[VisitId(it.value2())]?.patientId?.value) }
    }

    override fun visitsWithReports(visits: Set<UUID>): Set<UUID> =
        dsl
            .select(REPORT.VISIT_ID)
            .from(REPORT)
            .where(REPORT.VISIT_ID.`in`(visits))
            .fetchSet(REPORT.VISIT_ID)

    override fun delete(ids: Set<UUID>): List<StoredFile> {
        val versions = DSL.select(REPORT_VERSION.ID).from(REPORT_VERSION).where(REPORT_VERSION.REPORT_ID.`in`(ids))
        val deliveries = DSL.select(DELIVERY.ID).from(DELIVERY).where(DELIVERY.REPORT_ID.`in`(ids))
        val coSignings = DSL.select(CO_SIGNING.ID).from(CO_SIGNING).where(CO_SIGNING.REPORT_ID.`in`(ids))
        val files =
            dsl
                .select(REPORT_VERSION.FILE_KEY)
                .from(REPORT_VERSION)
                .where(REPORT_VERSION.REPORT_ID.`in`(ids))
                .fetch { StoredFile(it.value1()) }
        dsl.deleteFrom(OUTDATED_VERSION).where(OUTDATED_VERSION.VERSION_ID.`in`(versions)).execute()
        dsl.deleteFrom(DELIVERY_CODE).where(DELIVERY_CODE.DELIVERY_ID.`in`(deliveries)).execute()
        dsl.deleteFrom(DELIVERY).where(DELIVERY.REPORT_ID.`in`(ids)).execute()
        dsl.deleteFrom(HANDOVER).where(HANDOVER.REPORT_ID.`in`(ids)).execute()
        dsl.deleteFrom(REPORT_PRINT).where(REPORT_PRINT.REPORT_ID.`in`(ids)).execute()
        dsl.deleteFrom(SIGN_BATCH_ITEM).where(SIGN_BATCH_ITEM.REPORT_ID.`in`(ids)).execute()
        dsl.deleteFrom(CO_SIGNATURE).where(CO_SIGNATURE.CO_SIGNING_ID.`in`(coSignings)).execute()
        dsl.deleteFrom(CO_SIGNING).where(CO_SIGNING.REPORT_ID.`in`(ids)).execute()
        dsl.deleteFrom(REPORT_VERSION_MODEL).where(REPORT_VERSION_MODEL.VERSION_ID.`in`(versions)).execute()
        dsl.deleteFrom(REPORT_VERSION).where(REPORT_VERSION.REPORT_ID.`in`(ids)).execute()
        dsl.deleteFrom(REPORT).where(REPORT.ID.`in`(ids)).execute()
        return files
    }
}
