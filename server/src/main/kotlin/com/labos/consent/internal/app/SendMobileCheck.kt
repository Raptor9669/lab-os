package com.labos.consent.internal.app

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.domain.CodeScope
import com.labos.consent.internal.domain.MobileCheck
import com.labos.consent.internal.domain.MobileNotOnRecord
import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.integration.MessageChannel
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * Sends a one-time code, at the desk, to a mobile number on a patient's record, by SMS or WhatsApp,
 * in the language they read the notice in (REQ-CONS-003). Entering it back is the evidence a
 * capture records.
 */
@Service
internal class SendMobileCheck(
    private val policy: Policy,
    private val patients: Patients,
    private val mobileChecks: MobileChecks,
) {
    @Transactional
    fun send(
        patient: PatientId,
        mobile: String,
        channel: MessageChannel,
        language: String,
    ): MobileCheck {
        policy.require(ConsentPermissions.CAPTURE_CONSENT, Purpose.STATUTORY)
        val onRecord = patients.mobiles(patient) ?: throw ResourceNotFound("patient")
        val number = onRecord.firstOrNull { it.digits == mobile } ?: throw MobileNotOnRecord()
        val notice = mobileChecks.noticeIn(language)
        return mobileChecks.send(patient, number, channel, language, notice, CodeScope.Desk)
    }
}
