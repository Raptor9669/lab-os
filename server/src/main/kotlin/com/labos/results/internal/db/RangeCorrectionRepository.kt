package com.labos.results.internal.db

import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import com.labos.results.TestResultId
import com.labos.results.internal.db.jooq.Tables.RANGE_CORRECTION
import com.labos.results.internal.db.jooq.Tables.TEST_RESULT
import com.labos.results.internal.domain.RangeCorrection
import com.labos.results.internal.domain.TestResultStatus
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant

/** Where a list of test results by collection stands: the last one read. */
internal data class CollectedAfter(
    val collectedAt: Instant,
    val id: TestResultId,
)

/** Corrections of reference ranges, and the test results read by other ranges than their test's now (ADR-145). */
@Repository
internal class RangeCorrectionRepository(
    private val dsl: DSLContext,
) {
    fun insert(correction: RangeCorrection) {
        dsl
            .insertInto(RANGE_CORRECTION)
            .set(RANGE_CORRECTION.ID, correction.id)
            .set(RANGE_CORRECTION.TENANT_ID, TenantContext.current().value)
            .set(RANGE_CORRECTION.TEST_ID, correction.testId.value)
            .set(RANGE_CORRECTION.VERSION_ID, correction.versionId.value)
            .set(RANGE_CORRECTION.REASON, correction.reason)
            .set(RANGE_CORRECTION.APPROVED_AT, correction.approvedAt.atUtc())
            .set(RANGE_CORRECTION.APPROVED_BY, correction.approvedBy.value)
            .execute()
    }

    /** Makes [test] go by the ranges of [correction] from now on; [validated], it waits to be sent back before it is read by them. */
    fun apply(
        correction: RangeCorrection,
        test: TestResultId,
        validated: Boolean,
    ) {
        dsl
            .update(TEST_RESULT)
            .set(TEST_RESULT.RANGES_VERSION_ID, correction.versionId.value)
            .set(TEST_RESULT.RANGE_CORRECTION_ID, correction.id)
            .set(TEST_RESULT.RANGES_CORRECTED, validated)
            .set(TEST_RESULT.VERSION, TEST_RESULT.VERSION.plus(1))
            .where(TEST_RESULT.ID.eq(test.value))
            .execute()
    }

    /**
     * The results of [test] at [sites], collected [since], that are read by other ranges than those of
     * [version], the latest collected first, at most [limit], from after [after].
     */
    fun readByOthers(
        test: TestId,
        version: TestVersionId,
        sites: Collection<SiteId>,
        since: Instant,
        after: CollectedAfter?,
        limit: Int,
    ): List<CollectedAfter> =
        dsl
            .select(TEST_RESULT.COLLECTED_AT, TEST_RESULT.ID)
            .from(TEST_RESULT)
            .where(
                TEST_RESULT.TEST_ID.eq(test.value),
                TEST_RESULT.SITE_ID.`in`(sites.map { it.value }),
                TEST_RESULT.STATUS.`in`(TestResultStatus.entries.filterNot { it.dropped }.map { it.code }),
                DSL.coalesce(TEST_RESULT.RANGES_VERSION_ID, TEST_RESULT.TEST_VERSION_ID).ne(version.value),
                TEST_RESULT.COLLECTED_AT.ge(since.atUtc()),
            ).and(
                after?.let { DSL.row(TEST_RESULT.COLLECTED_AT, TEST_RESULT.ID).lt(it.collectedAt.atUtc(), it.id.value) }
                    ?: DSL.noCondition(),
            ).orderBy(TEST_RESULT.COLLECTED_AT.desc(), TEST_RESULT.ID.desc())
            .limit(limit)
            .fetch { CollectedAfter(checkNotNull(it.value1()).toInstant(), TestResultId(checkNotNull(it.value2()))) }
}
