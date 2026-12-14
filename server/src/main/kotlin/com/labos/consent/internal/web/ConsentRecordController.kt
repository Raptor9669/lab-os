package com.labos.consent.internal.web

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.app.CaptureConsent
import com.labos.consent.internal.app.FindConsents
import com.labos.consent.internal.app.InvitePatient
import com.labos.consent.internal.app.SendMobileCheck
import com.labos.consent.internal.app.WithdrawConsent
import com.labos.consent.internal.domain.InvitationState
import com.labos.consent.internal.domain.InvitationStatus
import com.labos.consent.internal.web.api.ConsentsApi
import com.labos.consent.internal.web.api.model.ConsentCapture
import com.labos.consent.internal.web.api.model.ConsentChoices
import com.labos.consent.internal.web.api.model.Invitation
import com.labos.consent.internal.web.api.model.InvitationChannel
import com.labos.consent.internal.web.api.model.InvitationRequest
import com.labos.consent.internal.web.api.model.MobileCheck
import com.labos.consent.internal.web.api.model.MobileCheckRequest
import com.labos.consent.internal.web.api.model.PatientConsents
import com.labos.consent.internal.web.api.model.Withdrawal
import com.labos.consent.internal.web.api.model.WithdrawalRequest
import com.labos.identity.PatientId
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.QrCodes
import com.labos.platform.Requires
import com.labos.platform.execute
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.util.UUID

/**
 * Patients' consents, captured at the desk (contract: contracts/openapi/consent/consent.yaml).
 * The tablet shows the notice; the patient ticks purposes, is sent a code, and enters it back. Or
 * the desk invites the patient to do the same on their own phone, and follows the invitation. At
 * the patient's request, the desk withdraws their consents.
 */
@RestController
internal class ConsentRecordController(
    private val sendMobileCheck: SendMobileCheck,
    private val captureConsent: CaptureConsent,
    private val invitePatient: InvitePatient,
    private val withdrawConsent: WithdrawConsent,
    private val findConsents: FindConsents,
    private val idempotency: Idempotency,
) : ConsentsApi {
    @Requires(ConsentPermissions.VIEW_CONSENT, Purpose.STATUTORY)
    override fun getPatientConsents(patientId: UUID): ResponseEntity<PatientConsents> =
        ResponseEntity.ok(findConsents.forPatient(PatientId(patientId)).toView())

    @Requires(ConsentPermissions.CAPTURE_CONSENT, Purpose.STATUTORY)
    override fun sendMobileCheck(
        patientId: UUID,
        idempotencyKey: UUID,
        mobileCheckRequest: MobileCheckRequest,
    ): ResponseEntity<MobileCheck> =
        idempotency
            .execute(idempotencyKey, SEND_CHECK_OPERATION, mapOf("patientId" to patientId, "request" to mobileCheckRequest)) {
                val check =
                    sendMobileCheck.send(
                        PatientId(patientId),
                        mobileCheckRequest.mobile,
                        mobileCheckRequest.channel.toChannel(),
                        mobileCheckRequest.language,
                    )
                IdempotentResponse.created(check.toView())
            }.toResponseEntity()

    /**
     * Checks the code first, in a transaction of its own, so a wrong code counts even though the
     * request fails; then records the capture once for the idempotency key.
     */
    @Requires(ConsentPermissions.CAPTURE_CONSENT, Purpose.STATUTORY)
    override fun captureConsent(
        patientId: UUID,
        idempotencyKey: UUID,
        consentChoices: ConsentChoices,
    ): ResponseEntity<ConsentCapture> {
        val patient = PatientId(patientId)
        captureConsent.checkCode(patient, consentChoices.mobileCheckId, consentChoices.code)
        return idempotency
            .execute(idempotencyKey, CAPTURE_OPERATION, mapOf("patientId" to patientId, "choices" to consentChoices)) {
                IdempotentResponse.created(captureConsent.capture(patient, consentChoices.toChoices()).toView())
            }.toResponseEntity { capture -> location(URI.create("$PATIENTS/$patientId/captures/${capture.id}")) }
    }

    /**
     * Issues the invitation once for the idempotency key. The link is the patient's credential, so
     * the stored response leaves it out, and only the response that issued it shows it.
     */
    @Requires(ConsentPermissions.CAPTURE_CONSENT, Purpose.STATUTORY)
    override fun invitePatient(
        patientId: UUID,
        idempotencyKey: UUID,
        invitationRequest: InvitationRequest,
    ): ResponseEntity<Invitation> {
        val patient = PatientId(patientId)
        var shownLink: String? = null
        val response =
            idempotency.execute(idempotencyKey, INVITE_OPERATION, mapOf("patientId" to patientId, "request" to invitationRequest)) {
                val issued =
                    when (invitationRequest.channel) {
                        InvitationChannel.QR -> {
                            invitePatient.byQrCode(patient).also { shownLink = it.link }
                        }

                        InvitationChannel.WEB -> {
                            val sendTo = invitationRequest.sendTo()
                            invitePatient.byMessage(patient, sendTo.mobile, sendTo.channel, sendTo.language)
                        }
                    }
                IdempotentResponse.created(InvitationState(issued.invitation, InvitationStatus.OPEN, null).toView())
            }
        val link = shownLink?.takeUnless { response.replayed }
        val shown = link?.let { response.copy(body = response.body.copy(link = it, qrCode = QrCodes.svg(it))) } ?: response
        return shown.toResponseEntity { invitation -> location(URI.create("$PATIENTS/$patientId/invitations/${invitation.id}")) }
    }

    @Requires(ConsentPermissions.VIEW_CONSENT, Purpose.STATUTORY)
    override fun getInvitation(
        patientId: UUID,
        invitationId: UUID,
    ): ResponseEntity<Invitation> = ResponseEntity.ok(findConsents.invitation(PatientId(patientId), invitationId).toView())

    @Requires(ConsentPermissions.VIEW_CONSENT, Purpose.STATUTORY)
    override fun getConsentCapture(
        patientId: UUID,
        captureId: UUID,
    ): ResponseEntity<ConsentCapture> = ResponseEntity.ok(findConsents.capture(PatientId(patientId), captureId).toView())

    @Requires(ConsentPermissions.CAPTURE_CONSENT, Purpose.STATUTORY)
    override fun withdrawConsent(
        patientId: UUID,
        idempotencyKey: UUID,
        withdrawalRequest: WithdrawalRequest,
    ): ResponseEntity<Withdrawal> =
        idempotency
            .execute(idempotencyKey, WITHDRAW_OPERATION, mapOf("patientId" to patientId, "request" to withdrawalRequest)) {
                IdempotentResponse.created(withdrawConsent.atDesk(PatientId(patientId), withdrawalRequest.purposes).toView())
            }.toResponseEntity { withdrawal -> location(URI.create("$PATIENTS/$patientId/withdrawals/${withdrawal.id}")) }

    @Requires(ConsentPermissions.VIEW_CONSENT, Purpose.STATUTORY)
    override fun getWithdrawal(
        patientId: UUID,
        withdrawalId: UUID,
    ): ResponseEntity<Withdrawal> = ResponseEntity.ok(withdrawConsent.find(PatientId(patientId), withdrawalId).toView())

    private companion object {
        const val PATIENTS = "/api/v1/consent/patients"
        const val WITHDRAW_OPERATION = "consent.withdrawal.record"
        const val SEND_CHECK_OPERATION = "consent.mobile-check.send"
        const val CAPTURE_OPERATION = "consent.capture.record"
        const val INVITE_OPERATION = "consent.invitation.issue"
    }
}
