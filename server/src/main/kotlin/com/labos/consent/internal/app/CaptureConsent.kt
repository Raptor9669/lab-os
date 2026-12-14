package com.labos.consent.internal.app

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.domain.Capture
import com.labos.consent.internal.domain.CaptureChannel
import com.labos.consent.internal.domain.CodeScope
import com.labos.consent.internal.domain.WrongCode
import com.labos.identity.PatientId
import com.labos.platform.Policy
import com.labos.platform.Purpose
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Records a patient's consent at the desk, purpose by purpose, against the exact notice version
 * they read (REQ-CONS-003), with the member of staff who helped.
 */
@Service
internal class CaptureConsent(
    private val policy: Policy,
    private val mobileChecks: MobileChecks,
    private val recorder: ConsentRecorder,
) {
    /**
     * Checks the code the patient entered, in a transaction of its own, so that a wrong code counts
     * against the check's tries even though the request fails. Call it before [capture].
     */
    @Transactional(noRollbackFor = [WrongCode::class])
    fun checkCode(
        patient: PatientId,
        mobileCheckId: UUID,
        code: String,
    ) {
        policy.require(ConsentPermissions.CAPTURE_CONSENT, Purpose.STATUTORY)
        mobileChecks.attempt(patient, mobileCheckId, code, CodeScope.Desk)
    }

    /** Records [choices] for [patient] as a capture at the desk, once [checkCode] has accepted the code. */
    @Transactional
    fun capture(
        patient: PatientId,
        choices: ConsentChoices,
    ): Capture {
        policy.require(ConsentPermissions.CAPTURE_CONSENT, Purpose.STATUTORY)
        val notice = recorder.noticeFor(choices)
        val check = mobileChecks.vouching(patient, choices.mobileCheckId, choices.code, CodeScope.Desk)
        return recorder.record(patient, choices, notice, check, CaptureChannel.DESK, invitation = null)
    }
}
