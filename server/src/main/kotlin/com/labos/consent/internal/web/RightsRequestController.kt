package com.labos.consent.internal.web

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.app.IdentityProof
import com.labos.consent.internal.app.RecordRightsRequest
import com.labos.consent.internal.app.ShownRequest
import com.labos.consent.internal.app.WorkRightsRequests
import com.labos.consent.internal.domain.RequestChannel
import com.labos.consent.internal.web.api.RightsRequestsApi
import com.labos.consent.internal.web.api.model.PatientRightsRequests
import com.labos.consent.internal.web.api.model.RequestClosing
import com.labos.consent.internal.web.api.model.RetentionReasonList
import com.labos.consent.internal.web.api.model.RightsRequest
import com.labos.consent.internal.web.api.model.RightsRequestList
import com.labos.consent.internal.web.api.model.RightsRequestOpening
import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.execute
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.time.Clock
import java.util.UUID
import com.labos.consent.internal.web.api.model.IdentityProof as IdentityProofView

/**
 * Patients' rights requests (contract: contracts/openapi/consent/consent.yaml, ADR-033). The desk
 * records the requests made to it; the lab admin checks identity, works each by its deadline, and
 * closes it with an answer.
 */
@RestController
internal class RightsRequestController(
    private val record: RecordRightsRequest,
    private val work: WorkRightsRequests,
    private val patients: Patients,
    private val idempotency: Idempotency,
    private val clock: Clock,
) : RightsRequestsApi {
    /**
     * Checks a code given as proof first, in a transaction of its own, so a wrong code counts even
     * though the request fails; then records the request once for the idempotency key.
     */
    @Requires(ConsentPermissions.OPEN_RIGHTS, Purpose.STATUTORY)
    override fun openRightsRequest(
        patientId: UUID,
        idempotencyKey: UUID,
        rightsRequestOpening: RightsRequestOpening,
    ): ResponseEntity<RightsRequest> {
        val patient = PatientId(patientId)
        val proof = rightsRequestOpening.identity?.toProof("identity")
        if (proof is IdentityProof.Code) record.checkCode(patient, proof.mobileCheckId, proof.code)
        return idempotency
            .execute(idempotencyKey, OPEN_OPERATION, mapOf("patientId" to patientId, "request" to rightsRequestOpening)) {
                val opened =
                    record.open(patient, rightsRequestOpening.toAsked(), RequestChannel.fromCode(rightsRequestOpening.channel.value), proof)
                IdempotentResponse.created(view(ShownRequest(opened, initialsOf(patient))))
            }.toResponseEntity { request -> location(URI.create("$REQUESTS/${request.id}")) }
    }

    @Requires(ConsentPermissions.OPEN_RIGHTS, Purpose.STATUTORY)
    override fun getPatientRightsRequests(patientId: UUID): ResponseEntity<PatientRightsRequests> {
        val patient = PatientId(patientId)
        val (requests, nominee) = record.forPatient(patient)
        val initials = initialsOf(patient)
        return ResponseEntity.ok(PatientRightsRequests(requests.map { view(ShownRequest(it, initials)) }, nominee?.toView()))
    }

    @Requires(ConsentPermissions.MANAGE_RIGHTS, Purpose.STATUTORY)
    override fun listRightsRequests(state: String): ResponseEntity<RightsRequestList> =
        ResponseEntity.ok(RightsRequestList(work.queue(open = state != CLOSED).map(::view)))

    @Requires(ConsentPermissions.MANAGE_RIGHTS, Purpose.STATUTORY)
    override fun getRightsRequest(requestId: UUID): ResponseEntity<RightsRequest> = ResponseEntity.ok(view(work.find(requestId)))

    /** Checks a code given as proof first, in a transaction of its own, so a wrong code counts. */
    @Requires(ConsentPermissions.MANAGE_RIGHTS, Purpose.STATUTORY)
    override fun checkRequestIdentity(
        requestId: UUID,
        identityProof: IdentityProofView,
    ): ResponseEntity<RightsRequest> {
        val proof = identityProof.toProof("identity")
        if (proof is IdentityProof.Code) work.checkCode(requestId, proof.mobileCheckId, proof.code)
        return ResponseEntity.ok(view(work.checkIdentity(requestId, proof)))
    }

    @Requires(ConsentPermissions.MANAGE_RIGHTS, Purpose.STATUTORY)
    override fun closeRightsRequest(
        requestId: UUID,
        requestClosing: RequestClosing,
    ): ResponseEntity<RightsRequest> = ResponseEntity.ok(view(work.close(requestId, requestClosing.toAsked())))

    @Requires(ConsentPermissions.MANAGE_RIGHTS, Purpose.STATUTORY)
    override fun listRetentionReasons(): ResponseEntity<RetentionReasonList> =
        ResponseEntity.ok(RetentionReasonList(work.keptReasons().map { it.toView() }))

    private fun view(shown: ShownRequest): RightsRequest = shown.request.toView(shown.initials, clock.instant(), work.escalationLead)

    private fun initialsOf(patient: PatientId): String = checkNotNull(patients.initials(patient)) { "Patient $patient has no initials" }

    private companion object {
        const val REQUESTS = "/api/v1/consent/rights-requests"
        const val OPEN_OPERATION = "consent.rights-request.open"
        const val CLOSED = "closed"
    }
}
