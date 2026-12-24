package com.labos.results.internal.db

import com.labos.orders.VisitId
import com.labos.orders.Visits
import com.labos.platform.RetainedRecord
import com.labos.platform.RetentionSource
import com.labos.platform.StoredFile
import com.labos.platform.atUtc
import com.labos.results.internal.db.jooq.Tables.CRITICAL_ALERT
import com.labos.results.internal.db.jooq.Tables.CRITICAL_CALL
import com.labos.results.internal.db.jooq.Tables.LATE_VALUE
import com.labos.results.internal.db.jooq.Tables.MIGRATED_RESULT
import com.labos.results.internal.db.jooq.Tables.REFLEX_ORDER
import com.labos.results.internal.db.jooq.Tables.RESULT
import com.labos.results.internal.db.jooq.Tables.RESULT_REVISION
import com.labos.results.internal.db.jooq.Tables.TEST_REOPENING
import com.labos.results.internal.db.jooq.Tables.TEST_RESULT
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/**
 * Test results past their period (ADR-115), with every value recorded, critical call and reopening.
 * They are the evidence behind the visit's report, so they wait for it to go first.
 */
@Repository
internal class ResultRetention(
    private val dsl: DSLContext,
    private val visits: Visits,
) : RetentionSource {
    override val kind = "results.test-results"
    override val scheduleKey = "reports"

    override fun pastPeriod(
        before: Instant,
        after: UUID?,
        limit: Int,
    ): List<RetainedRecord> {
        val at = before.atUtc()
        val found =
            dsl
                .select(TEST_RESULT.ID, TEST_RESULT.VISIT_ID)
                .from(TEST_RESULT)
                .where(TEST_RESULT.CREATED_AT.lt(at))
                .and(TEST_RESULT.VALIDATED_AT.isNull.or(TEST_RESULT.VALIDATED_AT.lt(at)))
                .and(after?.let(TEST_RESULT.ID::gt) ?: DSL.noCondition())
                .andNotExists(
                    dsl
                        .selectOne()
                        .from(RESULT)
                        .join(RESULT_REVISION)
                        .on(RESULT_REVISION.RESULT_ID.eq(RESULT.ID))
                        .where(RESULT.TEST_RESULT_ID.eq(TEST_RESULT.ID))
                        .and(RESULT_REVISION.RECORDED_AT.ge(at)),
                ).orderBy(TEST_RESULT.ID)
                .limit(limit)
                .fetch()
        val patients = visits.find(found.map { VisitId(it.value2()) }.toSet())
        return found.map { RetainedRecord(it.value1(), patients[VisitId(it.value2())]?.patientId?.value, it.value2()) }
    }

    override fun delete(ids: Set<UUID>): List<StoredFile> {
        val results = DSL.select(RESULT.ID).from(RESULT).where(RESULT.TEST_RESULT_ID.`in`(ids))
        val alerts = DSL.select(CRITICAL_ALERT.ID).from(CRITICAL_ALERT).where(CRITICAL_ALERT.TEST_RESULT_ID.`in`(ids))
        dsl.deleteFrom(CRITICAL_CALL).where(CRITICAL_CALL.ALERT_ID.`in`(alerts)).execute()
        dsl.deleteFrom(CRITICAL_ALERT).where(CRITICAL_ALERT.TEST_RESULT_ID.`in`(ids)).execute()
        dsl.deleteFrom(REFLEX_ORDER).where(REFLEX_ORDER.TEST_RESULT_ID.`in`(ids)).execute()
        dsl.deleteFrom(LATE_VALUE).where(LATE_VALUE.RESULT_ID.`in`(results)).execute()
        dsl.deleteFrom(TEST_REOPENING).where(TEST_REOPENING.TEST_RESULT_ID.`in`(ids)).execute()
        dsl.deleteFrom(RESULT_REVISION).where(RESULT_REVISION.RESULT_ID.`in`(results)).execute()
        dsl.deleteFrom(RESULT).where(RESULT.TEST_RESULT_ID.`in`(ids)).execute()
        dsl.deleteFrom(TEST_RESULT).where(TEST_RESULT.ID.`in`(ids)).execute()
        return emptyList()
    }
}

/** Results brought from the lab's earlier system, kept from when their sample was collected (ADR-115). */
@Repository
internal class MigratedResultRetention(
    private val dsl: DSLContext,
) : RetentionSource {
    override val kind = "results.migrated-results"
    override val scheduleKey = "reports"

    override fun pastPeriod(
        before: Instant,
        after: UUID?,
        limit: Int,
    ): List<RetainedRecord> =
        dsl
            .select(MIGRATED_RESULT.ID, MIGRATED_RESULT.PATIENT_ID)
            .from(MIGRATED_RESULT)
            .where(MIGRATED_RESULT.COLLECTED_AT.lt(before.atUtc()))
            .and(after?.let(MIGRATED_RESULT.ID::gt) ?: DSL.noCondition())
            .orderBy(MIGRATED_RESULT.ID)
            .limit(limit)
            .fetch { RetainedRecord(it.value1(), it.value2()) }

    override fun delete(ids: Set<UUID>): List<StoredFile> {
        dsl.deleteFrom(MIGRATED_RESULT).where(MIGRATED_RESULT.ID.`in`(ids)).execute()
        return emptyList()
    }
}
