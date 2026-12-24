package com.labos.identity.internal.app

import com.labos.identity.PatientId
import com.labos.identity.internal.IdentityFeatures
import com.labos.identity.internal.IdentityPermissions
import com.labos.identity.internal.db.PatientNumberSeries
import com.labos.identity.internal.db.PatientRepository
import com.labos.identity.internal.domain.Abha
import com.labos.identity.internal.domain.AbhaTaken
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

/** Gives a patient's record their ABHA number and address (REQ-IDEN-016, ADR-119), or takes them away. */
@Service
internal class ChangePatientAbha(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val patients: PatientRepository,
    private val numbers: PatientNumberSeries,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Makes [id]'s ABHA exactly what is given: a part left out is taken away. */
    @Transactional
    fun change(
        id: PatientId,
        number: String?,
        address: String?,
    ): Patient {
        entitlements.require(IdentityFeatures.PATIENTS)
        policy.require(IdentityPermissions.REGISTER, Purpose.CARE)
        val abha = Abha.of(number, address)
        // As registering does: an ABHA found free stays free until this commits.
        numbers.hold()
        val patient = patients.findById(id) ?: throw ResourceNotFound("patient")
        if (patient.mergedInto != null) throw PatientMerged()
        if (patient.details.abha == abha) return patient
        if (patients.hasAbha(abha, except = id)) throw AbhaTaken()
        patients.setAbha(id, abha, clock.nowMicros(), ActorContext.current().userId)
        auditLog.record(
            AuditEntry(
                "identity.patient.abha-changed",
                "identity.patient",
                id.value,
                Purpose.CARE,
                mapOf("number" to (abha.number != null), "address" to (abha.address != null)),
            ),
        )
        return checkNotNull(patients.findById(id))
    }
}
