package com.labos.identity.internal.app

import com.labos.identity.PatientId
import com.labos.identity.events.PatientRegistered
import com.labos.identity.internal.IdentityFeatures
import com.labos.identity.internal.IdentityPermissions
import com.labos.identity.internal.db.PatientNumberSeries
import com.labos.identity.internal.db.PatientRepository
import com.labos.identity.internal.domain.AbhaTaken
import com.labos.identity.internal.domain.LabReferenceTaken
import com.labos.identity.internal.domain.Patient
import com.labos.identity.internal.domain.PatientForm
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.IST
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Registers a patient in the current lab (implementation guide §22.7).
 *
 * This is the reference use case (guide §18, "the reference feature"): the policy check first,
 * then the domain checks, the change, its audit event and its domain event, all in one
 * transaction. Registering never merges: the desk checks [FindPatients.matches] first.
 *
 * A patient with a lab reference, the ID the lab's own LIS gave them, can be registered on every
 * plan, for the privacy kit; one without needs the patient index (ADR-036).
 */
@Service
internal class RegisterPatient(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val patients: PatientRepository,
    private val numbers: PatientNumberSeries,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    @Transactional
    fun register(form: PatientForm): Patient {
        if (form.labReference == null) entitlements.require(IdentityFeatures.PATIENTS)
        policy.require(IdentityPermissions.REGISTER, Purpose.CARE)
        val now = clock.nowMicros()
        val details = form.toDetails(today = now.atZone(IST).toLocalDate())
        // The counter first, as imports take it: a lab reference found free stays free until this commits.
        val number = numbers.next()
        if (details.labReference != null && patients.hasLabReference(details.labReference)) throw LabReferenceTaken()
        if (patients.hasAbha(details.abha)) throw AbhaTaken()
        val patient = Patient(PatientId.new(), number, details, registeredAt = now, version = 1)

        patients.insert(patient, by = ActorContext.current().userId?.value)
        auditLog.record(AuditEntry("identity.patient.registered", "identity.patient", patient.id.value, Purpose.CARE))
        events.publishEvent(PatientRegistered(Ids.new(), TenantContext.current(), now, patient.id))
        return patient
    }
}
