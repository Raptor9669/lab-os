package com.labos.results.internal.db

import com.labos.identity.PatientId
import com.labos.results.TestResultId
import com.labos.results.internal.db.jooq.Tables.TEST_RESULT
import com.labos.results.internal.domain.PatientBasis
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/**
 * The sex, age and pregnancy a test result's values are read against, when the patient's record or
 * what the visit says of a pregnancy is corrected (ADR-103, ADR-110).
 */
@Repository
internal class PatientReadingRepository(
    private val dsl: DSLContext,
) {
    /** Says validated [test]'s values were read against a sex, age or pregnancy since corrected; false when it says so already. */
    fun markCorrected(test: TestResultId): Boolean =
        dsl
            .update(TEST_RESULT)
            .set(TEST_RESULT.PATIENT_CORRECTED, true)
            .set(TEST_RESULT.VERSION, TEST_RESULT.VERSION.plus(1))
            .where(TEST_RESULT.ID.eq(test.value))
            .and(TEST_RESULT.PATIENT_CORRECTED.isFalse)
            .execute() == 1

    /** Makes [test] [patient]'s, as its visit moved to them (ADR-141). */
    fun belongTo(
        test: TestResultId,
        patient: PatientId,
    ) {
        dsl
            .update(TEST_RESULT)
            .set(TEST_RESULT.PATIENT_ID, patient.value)
            .where(TEST_RESULT.ID.eq(test.value))
            .execute()
    }

    /** Makes [test]'s values read against [patient], and the ranges it goes by, from now on. */
    fun readAgainst(
        test: TestResultId,
        patient: PatientBasis,
    ) {
        dsl
            .update(TEST_RESULT)
            .set(TEST_RESULT.PATIENT_SEX, patient.sex.code)
            .set(TEST_RESULT.AGE_DAYS, patient.ageDays)
            .set(TEST_RESULT.AGE_DAYS_FROM, patient.ageFromDays)
            .set(TEST_RESULT.AGE_DAYS_TO, patient.ageToDays)
            .set(TEST_RESULT.PREGNANCY, patient.pregnancy.code)
            .set(TEST_RESULT.PATIENT_CORRECTED, false)
            .set(TEST_RESULT.RANGES_CORRECTED, false)
            .set(TEST_RESULT.VERSION, TEST_RESULT.VERSION.plus(1))
            .where(TEST_RESULT.ID.eq(test.value))
            .execute()
    }
}
