package com.labos.results.internal.db

import com.labos.catalog.TestId
import com.labos.identity.PatientId
import com.labos.platform.atUtc
import com.labos.results.TestResultId
import com.labos.results.internal.db.jooq.Tables.RESULT
import com.labos.results.internal.db.jooq.Tables.RESULT_REVISION
import com.labos.results.internal.db.jooq.Tables.TEST_RESULT
import com.labos.results.internal.domain.Flag
import com.labos.results.internal.domain.PreviousValue
import com.labos.results.internal.domain.TestResultStatus
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant

/** The value a delta check compares a new one with (ADR-070). */
@Repository
internal class LastValueRepository(
    private val dsl: DSLContext,
) {
    /**
     * The last validated value of [parameterCode] of [test] on any of [patients], one person's
     * records, in any version (ADR-070): the current value of the latest of their other validated
     * test results collected from [from] to [to], in [unit], when it is a plain number.
     */
    fun lastValidated(
        patients: Set<PatientId>,
        test: TestId,
        parameterCode: String,
        unit: String,
        from: Instant,
        to: Instant,
        excluding: TestResultId,
    ): PreviousValue? =
        dsl
            .select(TEST_RESULT.ID, TEST_RESULT.COLLECTED_AT, RESULT_REVISION.REPORTED_VALUE)
            .from(TEST_RESULT)
            .join(RESULT)
            .on(RESULT.TENANT_ID.eq(TEST_RESULT.TENANT_ID), RESULT.TEST_RESULT_ID.eq(TEST_RESULT.ID))
            .join(RESULT_REVISION)
            .on(RESULT_REVISION.RESULT_ID.eq(RESULT.ID), RESULT_REVISION.NUMBER.eq(RESULT.REVISION))
            .where(
                TEST_RESULT.PATIENT_ID.`in`(patients.map { it.value }),
                TEST_RESULT.TEST_ID.eq(test.value),
                TEST_RESULT.STATUS.eq(TestResultStatus.VALIDATED.code),
                TEST_RESULT.ID.ne(excluding.value),
                TEST_RESULT.COLLECTED_AT.between(from.atUtc(), to.atUtc()),
                RESULT.PARAMETER_CODE.eq(parameterCode),
                RESULT_REVISION.UNIT.eq(unit),
                RESULT_REVISION.FLAG.notIn(Flag.UNREAD.map { it.code }),
                // A value behind a limit sign may be flagged (ADR-104), and is still no number to measure a change from.
                RESULT_REVISION.REPORTED_VALUE.likeRegex(PLAIN_NUMBER),
            ).orderBy(TEST_RESULT.COLLECTED_AT.desc(), TEST_RESULT.ID)
            .limit(1)
            .fetchOne()
            ?.let { (id, collectedAt, reported) ->
                reported.toBigDecimalOrNull()?.let { PreviousValue(it, id, collectedAt.toInstant()) }
            }

    private companion object {
        /** A reported value that is a number, and not one behind a limit sign. */
        const val PLAIN_NUMBER = """^[+-]?[0-9]+(\.[0-9]+)?$"""
    }
}
