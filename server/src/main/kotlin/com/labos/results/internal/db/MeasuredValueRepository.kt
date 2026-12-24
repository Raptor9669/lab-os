package com.labos.results.internal.db

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import com.labos.instruments.InstrumentResultId
import com.labos.platform.atUtc
import com.labos.results.internal.db.jooq.Tables.RESULT
import com.labos.results.internal.db.jooq.Tables.RESULT_REVISION
import com.labos.results.internal.db.jooq.Tables.TEST_RESULT
import com.labos.results.internal.domain.TestResultStatus
import com.labos.results.internal.domain.ValueSource
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** A parameter's current value from an analyzer, with the test result it is of. */
internal data class MeasuredValue(
    val testResultId: UUID,
    val sampleId: String,
    val parameterCode: String,
    val instrumentResultId: InstrumentResultId,
    val validatedAt: Instant?,
)

/** The reads `quality` makes of what an analyzer measured (ADR-126). */
@Repository
internal class MeasuredValueRepository(
    private val dsl: DSLContext,
) {
    /**
     * The current values of [parameterCodes] of [test] from [analyzer], recorded since [from], the
     * earliest [limit], of tests still in use.
     */
    fun recordedSince(
        analyzer: AnalyzerId,
        test: TestId,
        parameterCodes: Set<String>,
        from: Instant,
        limit: Int,
    ): List<MeasuredValue> =
        dsl
            .select(
                TEST_RESULT.ID,
                TEST_RESULT.SAMPLE_ID,
                TEST_RESULT.VALIDATED_AT,
                RESULT.PARAMETER_CODE,
                RESULT_REVISION.INSTRUMENT_RESULT_ID,
            ).from(RESULT_REVISION)
            .join(RESULT)
            .on(RESULT.ID.eq(RESULT_REVISION.RESULT_ID), RESULT.REVISION.eq(RESULT_REVISION.NUMBER))
            .join(TEST_RESULT)
            .on(TEST_RESULT.ID.eq(RESULT.TEST_RESULT_ID))
            .where(
                RESULT_REVISION.ANALYZER_ID.eq(analyzer.value),
                RESULT_REVISION.SOURCE.eq(ValueSource.ANALYZER.code),
                RESULT_REVISION.RECORDED_AT.ge(from.atUtc()),
                RESULT.PARAMETER_CODE.`in`(parameterCodes),
                TEST_RESULT.TEST_ID.eq(test.value),
                TEST_RESULT.STATUS.notIn(TestResultStatus.entries.filter { it.dropped }.map { it.code }),
            ).orderBy(RESULT_REVISION.RECORDED_AT, RESULT_REVISION.RESULT_ID)
            .limit(limit)
            .fetch { row ->
                MeasuredValue(
                    testResultId = row[TEST_RESULT.ID],
                    sampleId = row[TEST_RESULT.SAMPLE_ID],
                    parameterCode = row[RESULT.PARAMETER_CODE],
                    instrumentResultId = InstrumentResultId(checkNotNull(row[RESULT_REVISION.INSTRUMENT_RESULT_ID])),
                    validatedAt = row[TEST_RESULT.VALIDATED_AT]?.toInstant(),
                )
            }
}
