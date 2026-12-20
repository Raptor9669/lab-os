package com.labos.results.internal.db

import com.labos.identity.Sex
import com.labos.results.TestResultId
import com.labos.results.internal.db.jooq.Tables.TEST_RESULT
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** The sex and age a test result's values are read against, when the patient's record is corrected (ADR-103). */
@Repository
internal class PatientReadingRepository(
    private val dsl: DSLContext,
) {
    /** Says validated [test]'s values were read against a sex or age since corrected; false when it says so already. */
    fun markCorrected(test: TestResultId): Boolean =
        dsl
            .update(TEST_RESULT)
            .set(TEST_RESULT.PATIENT_CORRECTED, true)
            .set(TEST_RESULT.VERSION, TEST_RESULT.VERSION.plus(1))
            .where(TEST_RESULT.ID.eq(test.value))
            .and(TEST_RESULT.PATIENT_CORRECTED.isFalse)
            .execute() == 1

    /** Makes [test]'s values read against [sex] and [ageDays] from now on. */
    fun readAgainst(
        test: TestResultId,
        sex: Sex,
        ageDays: Int,
    ) {
        dsl
            .update(TEST_RESULT)
            .set(TEST_RESULT.PATIENT_SEX, sex.code)
            .set(TEST_RESULT.AGE_DAYS, ageDays)
            .set(TEST_RESULT.PATIENT_CORRECTED, false)
            .set(TEST_RESULT.VERSION, TEST_RESULT.VERSION.plus(1))
            .where(TEST_RESULT.ID.eq(test.value))
            .execute()
    }
}
