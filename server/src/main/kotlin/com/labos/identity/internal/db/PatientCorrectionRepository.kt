package com.labos.identity.internal.db

import com.labos.identity.PatientId
import com.labos.identity.internal.db.jooq.Tables.PATIENT
import com.labos.identity.internal.db.jooq.Tables.PATIENT_CORRECTION
import com.labos.identity.internal.db.jooq.Tables.PATIENT_NAME_TOKEN
import com.labos.identity.internal.domain.PatientCorrection
import com.labos.identity.internal.domain.PatientIdentity
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** Corrections to who a patient is (ADR-103): the record as corrected, and what it said before. */
@Repository
internal class PatientCorrectionRepository(
    private val dsl: DSLContext,
) {
    /** Locks [patient]'s record until the transaction ends, so two corrections of it never cross; false when the lab has none. */
    fun lock(patient: PatientId): Boolean =
        dsl.select(PATIENT.ID).from(PATIENT).where(PATIENT.ID.eq(patient.value)).forUpdate().fetchOne() != null

    /** Makes the record [correction] is of say [corrected], found by its new name's words too, and keeps what it said before. */
    fun apply(
        correction: PatientCorrection,
        corrected: PatientIdentity,
    ) {
        val tenantId = TenantContext.current().value
        val patient = correction.patientId.value
        val previous = correction.previous
        dsl
            .insertInto(PATIENT_CORRECTION)
            .set(PATIENT_CORRECTION.ID, correction.id)
            .set(PATIENT_CORRECTION.TENANT_ID, tenantId)
            .set(PATIENT_CORRECTION.PATIENT_ID, patient)
            .set(PATIENT_CORRECTION.PREVIOUS_FULL_NAME, previous.name.asEntered)
            .set(PATIENT_CORRECTION.PREVIOUS_SEX, previous.sex.code)
            .set(PATIENT_CORRECTION.PREVIOUS_BIRTH_DATE, previous.birthDate.date)
            .set(PATIENT_CORRECTION.PREVIOUS_BIRTH_DATE_PRECISION, previous.birthDate.precision.code)
            .set(PATIENT_CORRECTION.REASON, correction.reason)
            .set(PATIENT_CORRECTION.CORRECTED_AT, correction.correctedAt.atUtc())
            .set(PATIENT_CORRECTION.CORRECTED_BY, correction.correctedBy?.value)
            .execute()
        dsl
            .update(PATIENT)
            .set(PATIENT.FULL_NAME, corrected.name.asEntered)
            .set(PATIENT.NAME_SCRIPT, corrected.name.script)
            .set(PATIENT.NAME_LATIN, corrected.name.latin)
            .set(PATIENT.NAME_KEY, corrected.name.key)
            .set(PATIENT.SEX, corrected.sex.code)
            .set(PATIENT.BIRTH_DATE, corrected.birthDate.date)
            .set(PATIENT.BIRTH_DATE_PRECISION, corrected.birthDate.precision.code)
            .set(PATIENT.VERSION, PATIENT.VERSION.plus(1))
            .set(PATIENT.UPDATED_AT, correction.correctedAt.atUtc())
            .set(PATIENT.UPDATED_BY, correction.correctedBy?.value)
            .where(PATIENT.ID.eq(patient))
            .execute()
        // The earlier name's words stay, so the record is still found by the name old paperwork carries.
        corrected.name.tokens
            .fold(
                dsl.insertInto(
                    PATIENT_NAME_TOKEN,
                    PATIENT_NAME_TOKEN.TENANT_ID,
                    PATIENT_NAME_TOKEN.TOKEN,
                    PATIENT_NAME_TOKEN.PATIENT_ID,
                ),
            ) { insert, token -> insert.values(tenantId, token, patient) }
            .onConflictDoNothing()
            .execute()
    }
}
