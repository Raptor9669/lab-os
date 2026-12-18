package com.labos.results.internal.db

import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId
import com.labos.instruments.AnalyzerId
import com.labos.instruments.InstrumentResultId
import com.labos.platform.SiteId
import com.labos.platform.atUtc
import com.labos.results.internal.db.jooq.Tables.RESULT
import com.labos.results.internal.db.jooq.Tables.RESULT_REVISION
import com.labos.results.internal.db.jooq.Tables.TEST_RESULT
import com.labos.results.internal.domain.TestResultStatus
import com.labos.results.internal.domain.ValueSource
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** A validated test result LIS verification picked (ADR-085). */
internal data class PickedTestResult(
    val id: UUID,
    val visitId: UUID,
    val sampleId: String,
    val testId: TestId,
    val testVersionId: TestVersionId,
    val validatedAt: Instant,
)

/** A parameter's current value, from an analyzer. */
internal data class AnalyzerValue(
    val testResultId: UUID,
    val parameterCode: String,
    val instrumentResultId: InstrumentResultId,
    val analyzerId: AnalyzerId,
    val value: String,
    val reportedValue: String,
    val unit: String?,
)

/** The reads LIS verification makes of results (ADR-085). */
@Repository
internal class VerificationRepository(
    private val dsl: DSLContext,
) {
    /**
     * For each test with a current value from an analyzer validated at [site] in [from, until), the
     * first, middle and last of its test results by when they were validated. A test result made
     * before results knew its test (ADR-070) isn't picked.
     */
    fun pick(
        site: SiteId,
        from: Instant,
        until: Instant,
    ): List<PickedTestResult> {
        val fromAnalyzer =
            DSL.exists(
                DSL
                    .selectOne()
                    .from(RESULT)
                    .join(RESULT_REVISION)
                    .on(RESULT_REVISION.RESULT_ID.eq(RESULT.ID), RESULT_REVISION.NUMBER.eq(RESULT.REVISION))
                    .where(RESULT.TEST_RESULT_ID.eq(TEST_RESULT.ID), RESULT_REVISION.SOURCE.eq(ValueSource.ANALYZER.code)),
            )
        val position = DSL.rowNumber().over(DSL.partitionBy(TEST_RESULT.TEST_ID).orderBy(TEST_RESULT.VALIDATED_AT, TEST_RESULT.ID))
        val count = DSL.count().over(DSL.partitionBy(TEST_RESULT.TEST_ID))
        val candidates =
            DSL
                .select(
                    TEST_RESULT.ID,
                    TEST_RESULT.VISIT_ID,
                    TEST_RESULT.SAMPLE_ID,
                    TEST_RESULT.TEST_ID,
                    TEST_RESULT.TEST_VERSION_ID,
                    TEST_RESULT.VALIDATED_AT,
                    position.`as`(POSITION),
                    count.`as`(COUNT),
                ).from(TEST_RESULT)
                .where(
                    TEST_RESULT.SITE_ID.eq(site.value),
                    TEST_RESULT.STATUS.eq(TestResultStatus.VALIDATED.code),
                    TEST_RESULT.VALIDATED_AT.ge(from.atUtc()),
                    TEST_RESULT.VALIDATED_AT.lt(until.atUtc()),
                    TEST_RESULT.TEST_ID.isNotNull,
                    fromAnalyzer,
                ).asTable("candidate")
        val at = DSL.field(DSL.name(POSITION), Int::class.java)
        val of = DSL.field(DSL.name(COUNT), Int::class.java)
        return dsl
            .select(candidates.fields().toList())
            .from(candidates)
            .where(at.eq(1).or(at.eq(of)).or(at.eq(of.plus(1).div(2))))
            .fetch { row ->
                PickedTestResult(
                    id = checkNotNull(row[candidates.field(TEST_RESULT.ID)]),
                    visitId = checkNotNull(row[candidates.field(TEST_RESULT.VISIT_ID)]),
                    sampleId = checkNotNull(row[candidates.field(TEST_RESULT.SAMPLE_ID)]),
                    testId = TestId(checkNotNull(row[candidates.field(TEST_RESULT.TEST_ID)])),
                    testVersionId = TestVersionId(checkNotNull(row[candidates.field(TEST_RESULT.TEST_VERSION_ID)])),
                    validatedAt = checkNotNull(row[candidates.field(TEST_RESULT.VALIDATED_AT)]).toInstant(),
                )
            }
    }

    /** The current values of [testResults] that came from an analyzer. */
    fun analyzerValues(testResults: Collection<UUID>): List<AnalyzerValue> =
        if (testResults.isEmpty()) {
            emptyList()
        } else {
            dsl
                .select(
                    RESULT.TEST_RESULT_ID,
                    RESULT.PARAMETER_CODE,
                    RESULT_REVISION.INSTRUMENT_RESULT_ID,
                    RESULT_REVISION.ANALYZER_ID,
                    RESULT_REVISION.VALUE,
                    RESULT_REVISION.REPORTED_VALUE,
                    RESULT_REVISION.UNIT,
                ).from(RESULT)
                .join(RESULT_REVISION)
                .on(RESULT_REVISION.RESULT_ID.eq(RESULT.ID), RESULT_REVISION.NUMBER.eq(RESULT.REVISION))
                .where(RESULT.TEST_RESULT_ID.`in`(testResults), RESULT_REVISION.SOURCE.eq(ValueSource.ANALYZER.code))
                .orderBy(RESULT.TEST_RESULT_ID, RESULT.POSITION)
                .fetch { row ->
                    AnalyzerValue(
                        testResultId = row[RESULT.TEST_RESULT_ID],
                        parameterCode = row[RESULT.PARAMETER_CODE],
                        instrumentResultId = InstrumentResultId(checkNotNull(row[RESULT_REVISION.INSTRUMENT_RESULT_ID])),
                        analyzerId = AnalyzerId(checkNotNull(row[RESULT_REVISION.ANALYZER_ID])),
                        value = row[RESULT_REVISION.VALUE],
                        reportedValue = row[RESULT_REVISION.REPORTED_VALUE],
                        unit = row[RESULT_REVISION.UNIT],
                    )
                }
        }

    private companion object {
        const val POSITION = "position"
        const val COUNT = "count"
    }
}
