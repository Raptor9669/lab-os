package com.labos.identity.internal.app

import com.labos.identity.PatientId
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
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Gives a patient's record their own email address, for reports by email (ADR-081), or takes it
 * away. The desk gives it at registration or later, when the patient asks for reports by email.
 */
@Service
internal class ChangePatientEmail(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val patients: PatientRepository,
    private val auditLog: AuditLog,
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
        patients.setEmail(id, email, clock.nowMicros(), ActorContext.current().userId)
        auditLog.record(
            AuditEntry("identity.patient.email-changed", "identity.patient", id.value, Purpose.CARE, mapOf("given" to (email != null))),
        )
        return checkNotNull(patients.findById(id))
    }
}
