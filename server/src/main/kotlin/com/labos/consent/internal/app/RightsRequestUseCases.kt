package com.labos.consent.internal.app

import com.labos.consent.events.RightsRequestClosed
import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.db.CaptureRepository
import com.labos.consent.internal.db.RightsRequestRepository
import com.labos.consent.internal.domain.ClosureAsked
import com.labos.consent.internal.domain.CodeScope
import com.labos.consent.internal.domain.IdentityChecked
import com.labos.consent.internal.domain.InvalidClosure
import com.labos.consent.internal.domain.Nominee
import com.labos.consent.internal.domain.RequestAsked
import com.labos.consent.internal.domain.RequestChannel
import com.labos.consent.internal.domain.RequestClosure
import com.labos.consent.internal.domain.RequestOutcome
import com.labos.consent.internal.domain.RightsRequest
import com.labos.consent.internal.domain.RightsRequestType
import com.labos.consent.internal.domain.WrongCode
import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.RetentionEntry
import com.labos.platform.RetentionSchedule
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.util.UUID
import com.labos.consent.internal.domain.RightsRequestClosed as RequestIsClosed

/** A request, with the patient's initials, for the admin's queue and screens. */
internal data class ShownRequest(
    val request: RightsRequest,
    val initials: String,
)

/**
 * Recording at the desk the rights requests patients make there, by phone, by email or by letter
 * (REQ-CONS-006, ADR-033). Whoever takes consent records them, and sees a patient's requests.
 */
@Service
internal class RecordRightsRequest(
    private val policy: Policy,
    private val patients: Patients,
    private val requests: RightsRequestRepository,
    private val mobileChecks: MobileChecks,
    private val intake: RightsRequestIntake,
) {
    /** Checks a code given as proof first, in a transaction of its own, so a wrong one counts. Call it before [open]. */
    @Transactional(noRollbackFor = [WrongCode::class])
    fun checkCode(
        patient: PatientId,
        mobileCheckId: UUID,
        code: String,
    ) {
        policy.require(ConsentPermissions.OPEN_RIGHTS, Purpose.STATUTORY)
        mobileChecks.attempt(patient, mobileCheckId, code, CodeScope.Desk)
    }

    /** Records [asked] for [patient], received through [channel], with [proof] of who they are, if they gave it. */
    @Transactional
    fun open(
        patient: PatientId,
        asked: RequestAsked,
        channel: RequestChannel,
        proof: IdentityProof?,
    ): RightsRequest {
        policy.require(ConsentPermissions.OPEN_RIGHTS, Purpose.STATUTORY)
        require(channel in RequestChannel.STAFF) { "Staff record requests made to them" }
        patients.mobiles(patient) ?: throw ResourceNotFound("patient")
        return intake.open(patient, asked, channel, link = null, proof = proof)
    }

    /** [patient]'s requests, newest first, and the nominee they name now. */
    @Transactional(readOnly = true)
    fun forPatient(patient: PatientId): Pair<List<RightsRequest>, Nominee?> {
        policy.require(ConsentPermissions.OPEN_RIGHTS, Purpose.STATUTORY)
        patients.mobiles(patient) ?: throw ResourceNotFound("patient")
        return requests.forPatient(patient) to requests.currentNominee(patient)
    }
}

/**
 * The lab admin's work on rights requests: the queue by deadline, the identity check, and the
 * answer that closes each (REQ-CONS-006, ADR-033).
 */
@Service
internal class WorkRightsRequests(
    private val policy: Policy,
    private val patients: Patients,
    private val requests: RightsRequestRepository,
    private val captures: CaptureRepository,
    private val mobileChecks: MobileChecks,
    private val intake: RightsRequestIntake,
    private val schedule: RetentionSchedule,
    private val properties: RightsRequestProperties,
    private val events: ApplicationEventPublisher,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** How long before its deadline a request shows as due soon. */
    val escalationLead: Duration get() = properties.escalationLead

    /** The open requests, soonest due first; or, when [open] is false, the latest closed ones. */
    @Transactional(readOnly = true)
    fun queue(open: Boolean): List<ShownRequest> {
        policy.require(ConsentPermissions.MANAGE_RIGHTS, Purpose.STATUTORY)
        return (if (open) requests.open() else requests.closed(CLOSED_SHOWN)).map(::view)
    }

    @Transactional(readOnly = true)
    fun find(id: UUID): ShownRequest {
        policy.require(ConsentPermissions.MANAGE_RIGHTS, Purpose.STATUTORY)
        return view(requests.find(id) ?: throw ResourceNotFound(RightsRequestIntake.ENTITY))
    }

    /** The retention schedule's entries about patients, which an erasure may keep records under. */
    fun keptReasons(): List<RetentionEntry> {
        policy.require(ConsentPermissions.MANAGE_RIGHTS, Purpose.STATUTORY)
        return schedule.entries.filter { it.aboutPatients }
    }

    /** Checks a code given as proof first, in a transaction of its own, so a wrong one counts. Call it before [checkIdentity]. */
    @Transactional(noRollbackFor = [WrongCode::class])
    fun checkCode(
        id: UUID,
        mobileCheckId: UUID,
        code: String,
    ) {
        policy.require(ConsentPermissions.MANAGE_RIGHTS, Purpose.STATUTORY)
        val request = requests.find(id) ?: throw ResourceNotFound(RightsRequestIntake.ENTITY)
        mobileChecks.attempt(request.patientId, mobileCheckId, code, CodeScope.Desk)
    }

    /** Records that the patient's identity for request [id] is checked, by [proof]. */
    @Transactional
    fun checkIdentity(
        id: UUID,
        proof: IdentityProof,
    ): ShownRequest {
        policy.require(ConsentPermissions.MANAGE_RIGHTS, Purpose.STATUTORY)
        val request = openRequest(id)
        if (request.identity != null) throw IdentityChecked()
        captures.lockPatient(request.patientId)
        val check = intake.identityCheck(request.patientId, proof, CodeScope.Desk, clock.nowMicros())
        requests.recordIdentity(id, check)
        auditLog.record(
            AuditEntry(
                action = "consent.rights-request.identity-checked",
                entityType = RightsRequestIntake.ENTITY,
                entityId = id,
                purpose = Purpose.STATUTORY,
                detail = mapOf<String, Any>("patientId" to request.patientId.value) + intake.detailOf(check),
            ),
        )
        return view(request.copy(identity = check))
    }

    /**
     * Closes request [id] with [asked], and tells the patient. A completed nomination names its
     * nominee, replacing the patient's earlier one.
     */
    @Transactional
    fun close(
        id: UUID,
        asked: ClosureAsked,
    ): ShownRequest {
        policy.require(ConsentPermissions.MANAGE_RIGHTS, Purpose.STATUTORY)
        val request = openRequest(id)
        val reasons = schedule.entries.filter { it.aboutPatients }.map { it.key }.toSet()
        asked.problems(request, reasons).takeIf { it.isNotEmpty() }?.let { throw InvalidClosure(it) }
        val closure =
            RequestClosure(
                outcome = asked.outcome,
                response = asked.response.trim(),
                kept = asked.kept,
                closedAt = clock.nowMicros(),
                closedBy = requireNotNull(ActorContext.current().userId) { "Only staff close requests" }.value,
            )
        requests.close(id, closure)
        if (request.type == RightsRequestType.NOMINATION && closure.outcome == RequestOutcome.COMPLETED) {
            requests.replaceNominee(request.patientId, id, checkNotNull(request.nominee), closure.closedAt)
        }
        val closed = request.copy(closure = closure)
        val answer = intake.write(closed, RightsRequestIntake.ANSWERED, mapOf("date" to intake.date(request.receivedAt)))
        events.publishEvent(
            RightsRequestClosed(
                Ids.new(),
                TenantContext.current(),
                closure.closedAt,
                id,
                request.patientId,
                request.type.code,
                closure.outcome.code,
            ),
        )
        auditLog.record(
            AuditEntry(
                action = "consent.rights-request.closed",
                entityType = RightsRequestIntake.ENTITY,
                entityId = id,
                purpose = Purpose.STATUTORY,
                detail =
                    buildMap {
                        put("patientId", request.patientId.value)
                        put("outcome", closure.outcome.code)
                        if (closure.kept.isNotEmpty()) put("kept", closure.kept.joinToString(","))
                        answer?.let { put("messageId", it.value) }
                    },
            ),
        )
        return view(closed)
    }

    /** Request [id], locked, while it is open. */
    private fun openRequest(id: UUID): RightsRequest {
        val request = requests.findForUpdate(id) ?: throw ResourceNotFound(RightsRequestIntake.ENTITY)
        if (request.closure != null) throw RequestIsClosed()
        return request
    }

    private fun view(request: RightsRequest): ShownRequest =
        ShownRequest(request, checkNotNull(patients.initials(request.patientId)) { "Request ${request.id} names a missing patient" })

    private companion object {
        const val CLOSED_SHOWN = 100
    }
}
