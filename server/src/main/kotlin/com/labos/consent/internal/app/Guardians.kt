package com.labos.consent.internal.app

import com.labos.consent.internal.domain.Guardian
import com.labos.consent.internal.domain.GuardianNumberNeeded
import com.labos.identity.PatientId
import com.labos.identity.PatientMobile
import com.labos.identity.Patients
import com.labos.platform.ResourceNotFound
import com.labos.platform.todayInIst
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Whether a parent or guardian chooses for a patient, and on which numbers of the record they
 * confirm it (REQ-CONS-013, ADR-132). It runs in the calling use case's transaction, which has
 * checked its permission.
 */
@Component
internal class Guardians(
    private val patients: Patients,
    private val clock: Clock,
) {
    /** Whether [patient] may be under 18 today. */
    fun neededFor(patient: PatientId): Boolean {
        val demographics = patients.demographics(patient) ?: throw ResourceNotFound("patient")
        return Guardian.neededFor(demographics.born, clock.todayInIst())
    }

    /** Refuses [number] when [patient] may be under 18 and it isn't a parent's or guardian's. */
    fun requireConfirming(
        patient: PatientId,
        number: PatientMobile,
    ) {
        if (!Guardian.holds(number.relationship) && neededFor(patient)) throw GuardianNumberNeeded()
    }
}
