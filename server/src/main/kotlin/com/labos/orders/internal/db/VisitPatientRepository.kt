package com.labos.orders.internal.db

import com.labos.identity.PatientDemographics
import com.labos.identity.PatientId
import com.labos.identity.Sex
import com.labos.orders.VisitId
import com.labos.orders.internal.db.jooq.Tables.VISIT
import com.labos.orders.internal.db.jooq.Tables.VISIT_PATIENT_CORRECTION
import com.labos.platform.Ids
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** The name, sex and birth date a visit goes by since its patient's record was corrected (ADR-103). */
internal data class CorrectedPatient(
    val fullName: String,
    val sex: Sex,
    val birthDate: LocalDate,
    val birthDateApproximate: Boolean,
) {
    /** Whether a result reads differently for [other]: reference ranges go by sex and age. */
    fun differsClinicallyFrom(other: CorrectedPatient): Boolean = sex != other.sex || birthDate != other.birthDate

    override fun toString(): String = "CorrectedPatient"
}

/**
 * The corrections to the copy each visit keeps of its patient's details (ADR-103). A visit's row
 * is never changed: it says what the desk took down that day, and the latest correction, if any,
 * says what the visit goes by.
 */
@Repository
internal class VisitPatientRepository(
    private val dsl: DSLContext,
) {
    /** The latest correction of each of [visits] that has one. */
    fun latest(visits: Collection<UUID>): Map<UUID, CorrectedPatient> =
        if (visits.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(
                    VISIT_PATIENT_CORRECTION.VISIT_ID,
                    VISIT_PATIENT_CORRECTION.PATIENT_NAME,
                    VISIT_PATIENT_CORRECTION.PATIENT_SEX,
                    VISIT_PATIENT_CORRECTION.PATIENT_BIRTH_DATE,
                    VISIT_PATIENT_CORRECTION.PATIENT_BIRTH_APPROXIMATE,
                ).distinctOn(VISIT_PATIENT_CORRECTION.VISIT_ID)
                .from(VISIT_PATIENT_CORRECTION)
                .where(VISIT_PATIENT_CORRECTION.VISIT_ID.`in`(visits))
                .orderBy(
                    VISIT_PATIENT_CORRECTION.VISIT_ID,
                    VISIT_PATIENT_CORRECTION.CORRECTED_AT.desc(),
                    VISIT_PATIENT_CORRECTION.ID.desc(),
                ).fetch()
                .associate { it.value1() to CorrectedPatient(it.value2(), Sex.fromCode(it.value3()), it.value4(), it.value5()) }
        }

    /**
     * Makes each of [patient]'s visits go by [corrected] from [at], and names those that went by
     * something else: first those whose sex or birth date changed, then those where only the name did.
     */
    fun correct(
        patient: PatientId,
        corrected: PatientDemographics,
        at: Instant,
    ): Pair<List<VisitId>, List<VisitId>> {
        val taken =
            dsl
                .select(VISIT.ID, VISIT.PATIENT_NAME, VISIT.PATIENT_SEX, VISIT.PATIENT_BIRTH_DATE, VISIT.PATIENT_BIRTH_APPROXIMATE)
                .from(VISIT)
                .where(VISIT.PATIENT_ID.eq(patient.value))
                .orderBy(VISIT.ID)
                .forUpdate()
                .fetch()
                .associate { it.value1() to CorrectedPatient(it.value2(), Sex.fromCode(it.value3()), it.value4(), it.value5()) }
        val current = taken + latest(taken.keys)
        val now = CorrectedPatient(corrected.fullName, corrected.sex, corrected.birthDate, corrected.birthDateApproximate)
        val changed = current.filterValues { it != now }
        changed.keys.forEach { visit ->
            dsl
                .insertInto(VISIT_PATIENT_CORRECTION)
                .set(VISIT_PATIENT_CORRECTION.ID, Ids.new())
                .set(VISIT_PATIENT_CORRECTION.TENANT_ID, TenantContext.current().value)
                .set(VISIT_PATIENT_CORRECTION.VISIT_ID, visit)
                .set(VISIT_PATIENT_CORRECTION.PATIENT_NAME, now.fullName)
                .set(VISIT_PATIENT_CORRECTION.PATIENT_SEX, now.sex.code)
                .set(VISIT_PATIENT_CORRECTION.PATIENT_BIRTH_DATE, now.birthDate)
                .set(VISIT_PATIENT_CORRECTION.PATIENT_BIRTH_APPROXIMATE, now.birthDateApproximate)
                .set(VISIT_PATIENT_CORRECTION.CORRECTED_AT, at.atUtc())
                .execute()
        }
        val (clinical, named) = changed.entries.partition { it.value.differsClinicallyFrom(now) }
        return clinical.map { VisitId(it.key) } to named.map { VisitId(it.key) }
    }

    companion object {
        /** The patient's name a visit goes by, in a query that joins `orders.visit`: its latest correction's, or its own. */
        val CURRENT_NAME: Field<String> =
            DSL.coalesce(
                DSL.field(
                    DSL
                        .select(VISIT_PATIENT_CORRECTION.PATIENT_NAME)
                        .from(VISIT_PATIENT_CORRECTION)
                        .where(VISIT_PATIENT_CORRECTION.VISIT_ID.eq(VISIT.ID))
                        .orderBy(VISIT_PATIENT_CORRECTION.CORRECTED_AT.desc(), VISIT_PATIENT_CORRECTION.ID.desc())
                        .limit(1),
                ),
                VISIT.PATIENT_NAME,
            ).`as`("current_patient_name")
    }
}
