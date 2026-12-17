package com.labos.identity.internal.app

import com.labos.identity.PractitionerId
import com.labos.identity.Practitioners
import com.labos.identity.ReferringPractitioner
import com.labos.identity.internal.IdentityFeatures
import com.labos.identity.internal.IdentityPermissions
import com.labos.identity.internal.db.PractitionerRepository
import com.labos.identity.internal.domain.InvalidPractitioner
import com.labos.identity.internal.domain.Practitioner
import com.labos.identity.internal.domain.PractitionerForm
import com.labos.identity.internal.domain.PractitionerRegistered
import com.labos.identity.internal.domain.PractitionerTerms
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * The lab's practitioner index (REQ-IDEN-011, ADR-018, ADR-057): the desk adds referring doctors
 * by their registration, and finds them by name or registration number.
 */
@Service
internal class PractitionerIndex(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val practitioners: PractitionerRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) : Practitioners {
    @Transactional
    fun register(form: PractitionerForm): Practitioner {
        entitlements.require(IdentityFeatures.PATIENTS)
        policy.require(IdentityPermissions.REGISTER_PRACTITIONERS, Purpose.CARE)
        val (details, errors) = PractitionerTerms.check(form)
        if (details == null) throw InvalidPractitioner(errors)
        if (practitioners.isRegistered(details)) throw PractitionerRegistered()
        val practitioner =
            Practitioner(
                id = PractitionerId.new(),
                name = details.name,
                qualification = details.qualification,
                registerKind = details.registerKind,
                registerState = details.registerState,
                registrationNumber = details.registrationNumber,
                hprId = details.hprId,
                createdAt = clock.nowMicros(),
            )
        practitioners.insert(practitioner, ActorContext.current().userId)
        auditLog.record(
            AuditEntry(
                "identity.practitioner.registered",
                "identity.practitioner",
                practitioner.id.value,
                Purpose.CARE,
                detail = mapOf("registerKind" to practitioner.registerKind.code, "hpr" to (practitioner.hprId != null)),
            ),
        )
        return practitioner
    }

    @Transactional(readOnly = true)
    fun search(query: String): List<Practitioner> {
        entitlements.require(IdentityFeatures.PATIENTS)
        policy.require(IdentityPermissions.VIEW_PRACTITIONERS, Purpose.CARE)
        val parsed = PractitionerTerms.query(query) ?: throw InvalidPractitioner(listOf(FieldError("query", "Required")))
        return practitioners.search(parsed, MAX_FOUND)
    }

    @Transactional(readOnly = true)
    override fun referring(practitioner: PractitionerId): ReferringPractitioner? =
        practitioners.find(practitioner)?.let { ReferringPractitioner(it.id, it.name.asEntered, it.qualification) }

    private companion object {
        const val MAX_FOUND = 20
    }
}
