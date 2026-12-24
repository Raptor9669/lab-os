package com.labos.identity.internal.app

import com.labos.identity.PatientId
import com.labos.identity.events.PatientContactRemoved
import com.labos.identity.internal.IdentityFeatures
import com.labos.identity.internal.IdentityPermissions
import com.labos.identity.internal.db.PatientRepository
import com.labos.identity.internal.domain.EmailAddress
import com.labos.identity.internal.domain.Patient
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
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Gives a patient's record their own email address, for reports by email (ADR-081), or takes it
 * away. The desk gives it at registration or later, when the patient asks for reports by email. Links
 * sent to an address taken off the record stop opening (ADR-140).
 */
@Service
internal class ChangePatientEmail(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val patients: PatientRepository,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** Sets [id]'s email to [entered], or takes it away when [entered] is null or blank. */
    @Transactional
    fun change(
        id: PatientId,
        entered: String?,
    ): Patient {
        entitlements.require(IdentityFeatures.PATIENTS)
        policy.require(IdentityPermissions.REGISTER, Purpose.CARE)
        val email = entered?.takeIf { it.isNotBlank() }?.let(EmailAddress::of)
        val patient = patients.findById(id) ?: throw ResourceNotFound("patient")
        if (patient.mergedInto != null) throw PatientMerged()
        val now = clock.nowMicros()
        val by = checkNotNull(ActorContext.current().userId) { "A member of staff changes the address" }
        patients.setEmail(id, email, now, by)
        auditLog.record(
            AuditEntry("identity.patient.email-changed", "identity.patient", id.value, Purpose.CARE, mapOf("given" to (email != null))),
        )
        val previous = patient.details.email
        if (previous != null && previous != email) {
            events.publishEvent(PatientContactRemoved(Ids.new(), TenantContext.current(), now, id, by))
        }
        return checkNotNull(patients.findById(id))
    }
}
