package com.labos.identity.internal.app

import com.labos.identity.PatientId
import com.labos.identity.events.PatientCorrected
import com.labos.identity.internal.IdentityFeatures
import com.labos.identity.internal.IdentityPermissions
import com.labos.identity.internal.db.PatientCorrectionRepository
import com.labos.identity.internal.db.PatientRepository
import com.labos.identity.internal.domain.CorrectionForm
import com.labos.identity.internal.domain.CorrectionTerms
import com.labos.identity.internal.domain.Patient
import com.labos.identity.internal.domain.PatientCorrection
import com.labos.identity.internal.domain.PatientIdentity
import com.labos.identity.internal.domain.PatientMerged
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import com.labos.platform.todayInIst
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Corrects a patient's name, sex or birth date when the record is wrong (REQ-IDEN-014, ADR-103).
 * The record keeps what it said before, with the reason. Visits keep their own copy of these
 * details: orders hears of the correction and brings the copies up to date, and results reads its
 * values against the corrected sex and age.
 */
@Service
internal class CorrectPatient(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val patients: PatientRepository,
    private val corrections: PatientCorrectionRepository,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** Makes [id]'s record say what [form] does; a form that says what the record already does changes nothing. */
    @Transactional
    fun correct(
        id: PatientId,
        form: CorrectionForm,
    ): Patient {
        entitlements.require(IdentityFeatures.PATIENTS)
        policy.require(IdentityPermissions.CORRECT, Purpose.CARE)
        val reason = CorrectionTerms.reason(form.reason)
        if (!corrections.lock(id)) throw ResourceNotFound("patient")
        val patient = checkNotNull(patients.findById(id))
        if (patient.mergedInto != null) throw PatientMerged()
        val previous = PatientIdentity(patient.details.name, patient.details.sex, patient.details.birthDate)
        val corrected = form.toIdentity(clock.todayInIst(), previous.birthDate)
        if (corrected.says(previous)) return patient
        val now = clock.nowMicros()
        corrections.apply(PatientCorrection(Ids.new(), id, previous, reason, now, ActorContext.current().userId), corrected)
        auditLog.record(
            AuditEntry(
                "identity.patient.corrected",
                "identity.patient",
                id.value,
                Purpose.CARE,
                mapOf(
                    "name" to (corrected.name.asEntered != previous.name.asEntered),
                    "sex" to (corrected.sex != previous.sex),
                    "birthDate" to (corrected.birthDate != previous.birthDate),
                ),
            ),
        )
        events.publishEvent(PatientCorrected(Ids.new(), TenantContext.current(), now, id, corrected.differsClinicallyFrom(previous)))
        return checkNotNull(patients.findById(id))
    }
}
