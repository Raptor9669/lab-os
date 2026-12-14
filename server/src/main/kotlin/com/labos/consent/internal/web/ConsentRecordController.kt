package com.labos.consent.internal.web

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.app.CaptureConsent
import com.labos.consent.internal.app.FindConsents
import com.labos.consent.internal.app.SendMobileCheck
import com.labos.consent.internal.domain.CaptureChannel
import com.labos.consent.internal.web.api.ConsentsApi
import com.labos.consent.internal.web.api.model.ConsentCapture
import com.labos.consent.internal.web.api.model.ConsentChoices
import com.labos.consent.internal.web.api.model.MobileCheck
import com.labos.consent.internal.web.api.model.MobileCheckRequest
import com.labos.consent.internal.web.api.model.PatientConsents
import com.labos.identity.PatientId
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.execute
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.util.UUID

/**
 * Patients' consents, captured at the desk (contract: contracts/openapi/consent/consent.yaml).
 * The tablet shows the notice; the patient ticks purposes, is sent a code, and enters it back.
 */
@RestController
internal class ConsentRecordController(
    private val sendMobileCheck: SendMobileCheck,
    private val captureConsent: CaptureConsent,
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
                IdempotentResponse.created(captureConsent.capture(patient, consentChoices.toChoices(), CaptureChannel.DESK).toView())
            }.toResponseEntity { capture -> location(URI.create("$PATIENTS/$patientId/captures/${capture.id}")) }
    }

    @Requires(ConsentPermissions.VIEW_CONSENT, Purpose.STATUTORY)
    override fun getConsentCapture(
        patientId: UUID,
        captureId: UUID,
    ): ResponseEntity<ConsentCapture> = ResponseEntity.ok(findConsents.capture(PatientId(patientId), captureId).toView())

    private companion object {
        const val PATIENTS = "/api/v1/consent/patients"
        const val SEND_CHECK_OPERATION = "consent.mobile-check.send"
        const val CAPTURE_OPERATION = "consent.capture.record"
    }
}
