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
import com.labos.platform.ResourceNotFound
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
                mobile = details.mobile,
            )
        practitioners.insert(practitioner, ActorContext.current().userId)
        auditLog.record(
            AuditEntry(
                "identity.practitioner.registered",
                "identity.practitioner",
                practitioner.id.value,
                Purpose.CARE,
                detail =
                    mapOf(
                        "registerKind" to practitioner.registerKind.code,
                        "hpr" to (practitioner.hprId != null),
                        "mobile" to (practitioner.mobile != null),
                    ),
            ),
        )
        return practitioner
    }

    /**
     * Corrects [id]'s name, qualification or registration, taken down wrong from a slip (REQ-IDEN-018, ADR-148).
     * Their mobile number stays, and a visit keeps the doctor's name as it was when it was made.
     */
    @Transactional
    fun correct(
        id: PractitionerId,
        form: PractitionerForm,
    ): Practitioner {
        entitlements.require(IdentityFeatures.PATIENTS)
        policy.require(IdentityPermissions.REGISTER_PRACTITIONERS, Purpose.CARE)
        val (details, errors) = PractitionerTerms.check(form)
        if (details == null) throw InvalidPractitioner(errors)
        val before = practitioners.lock(id) ?: throw ResourceNotFound("practitioner")
        if (practitioners.isRegistered(details, except = id)) throw PractitionerRegistered()
        val after =
            before.copy(
                name = details.name,
                qualification = details.qualification,
                registerKind = details.registerKind,
                registerState = details.registerState,
                registrationNumber = details.registrationNumber,
                hprId = details.hprId,
            )
        if (after == before) return before
        practitioners.correct(after)

        fun registration(of: Practitioner) = Triple(of.registerKind, of.registerState, of.registrationNumber)
        auditLog.record(
            AuditEntry(
                "identity.practitioner.corrected",
                "identity.practitioner",
                id.value,
                Purpose.CARE,
                detail =
                    mapOf(
                        "name" to (after.name != before.name),
                        "qualification" to (after.qualification != before.qualification),
                        "registration" to (registration(after) != registration(before)),
                        "hpr" to (after.hprId != before.hprId),
                    ),
            ),
        )
        return after
    }

    /** Gives [id]'s mobile number for the doctor's copy of reports, or takes it away when [entered] is null (ADR-080). */
    @Transactional
    fun changeMobile(
        id: PractitionerId,
        entered: String?,
    ): Practitioner {
        entitlements.require(IdentityFeatures.PATIENTS)
        policy.require(IdentityPermissions.REGISTER_PRACTITIONERS, Purpose.CARE)
        val mobile = PractitionerTerms.mobile(entered)
        if (entered != null && mobile == null) throw InvalidPractitioner(listOf(FieldError("mobile", "Format")))
        if (!practitioners.setMobile(id, mobile)) throw ResourceNotFound("practitioner")
        auditLog.record(
            AuditEntry(
                "identity.practitioner.mobile-changed",
                "identity.practitioner",
                id.value,
                Purpose.CARE,
                mapOf("given" to (mobile != null)),
            ),
        )
        return checkNotNull(practitioners.find(id))
    }

    @Transactional(readOnly = true)
    fun search(query: String): List<Practitioner> {
        entitlements.requireReadable(IdentityFeatures.PATIENTS)
        policy.require(IdentityPermissions.VIEW_PRACTITIONERS, Purpose.CARE)
        val parsed = PractitionerTerms.query(query) ?: throw InvalidPractitioner(listOf(FieldError("query", "Required")))
        return practitioners.search(parsed, MAX_FOUND)
    }

    @Transactional(readOnly = true)
    override fun referring(practitioner: PractitionerId): ReferringPractitioner? =
        practitioners.find(practitioner)?.let { ReferringPractitioner(it.id, it.name.asEntered, it.qualification) }

    @Transactional(readOnly = true)
    override fun mobile(practitioner: PractitionerId): String? = practitioners.find(practitioner)?.mobile

    private companion object {
        const val MAX_FOUND = 20
    }
}
