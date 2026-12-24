package com.labos.identity.internal.app

import com.labos.identity.PatientId
import com.labos.identity.events.PatientContactRemoved
import com.labos.identity.internal.IdentityFeatures
import com.labos.identity.internal.IdentityPermissions
import com.labos.identity.internal.db.PatientContactRepository
import com.labos.identity.internal.db.PatientCorrectionRepository
import com.labos.identity.internal.db.PatientRepository
import com.labos.identity.internal.domain.ContactChange
import com.labos.identity.internal.domain.CorrectionTerms
import com.labos.identity.internal.domain.Patient
import com.labos.identity.internal.domain.PatientForm
import com.labos.identity.internal.domain.PatientMerged
import com.labos.identity.internal.domain.toContacts
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaleVersion
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Adds, corrects or removes the mobile numbers on a patient's record (REQ-IDEN-017, ADR-140). Reports
 * go to these numbers on their own, so a wrong digit sends them to a stranger: the record keeps what
 * it said before, with the reason, and what was sent to a removed number stops opening.
 */
@Service
internal class ChangePatientContacts(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val patients: PatientRepository,
    private val corrections: PatientCorrectionRepository,
    private val contacts: PatientContactRepository,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** Makes [id]'s numbers exactly [entered], in order, if the record is still at [expectedVersion]. */
    @Transactional
    fun change(
        id: PatientId,
        entered: List<PatientForm.ContactForm>,
        reason: String?,
        expectedVersion: Int,
    ): Patient {
        entitlements.require(IdentityFeatures.PATIENTS)
        policy.require(IdentityPermissions.CORRECT, Purpose.CARE)
        val why = CorrectionTerms.reason(reason)
        val changed = entered.toContacts()
        if (!corrections.lock(id)) throw ResourceNotFound("patient")
        val patient = checkNotNull(patients.findById(id))
        if (patient.mergedInto != null) throw PatientMerged()
        if (patient.version != expectedVersion) throw StaleVersion()
        val previous = patient.details.contacts
        if (changed == previous) return patient
        val now = clock.nowMicros()
        val by = checkNotNull(ActorContext.current().userId) { "A member of staff changes the numbers" }
        contacts.apply(ContactChange(Ids.new(), id, previous, why, now, by), changed)
        val before = previous.map { it.mobile }.toSet()
        val after = changed.map { it.mobile }.toSet()
        val removed = (before - after).size
        auditLog.record(
            AuditEntry(
                "identity.patient.contacts-changed",
                "identity.patient",
                id.value,
                Purpose.CARE,
                mapOf("added" to (after - before).size, "removed" to removed),
            ),
        )
        if (removed > 0) events.publishEvent(PatientContactRemoved(Ids.new(), TenantContext.current(), now, id, by))
        return checkNotNull(patients.findById(id))
    }
}
