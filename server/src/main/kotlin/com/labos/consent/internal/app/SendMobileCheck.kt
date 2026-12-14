package com.labos.consent.internal.app

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.db.MobileCheckRepository
import com.labos.consent.internal.db.NoticeRepository
import com.labos.consent.internal.domain.InvalidCapture
import com.labos.consent.internal.domain.MessageNames
import com.labos.consent.internal.domain.MobileCheck
import com.labos.consent.internal.domain.MobileNotOnRecord
import com.labos.consent.internal.domain.NoticeNotPublished
import com.labos.consent.internal.domain.NoticeVersion
import com.labos.consent.internal.domain.OneTimeCode
import com.labos.consent.internal.domain.PatientNotice
import com.labos.consent.internal.domain.TooManyCodes
import com.labos.identity.PatientId
import com.labos.identity.PatientMobile
import com.labos.identity.Patients
import com.labos.integration.MessageChannel
import com.labos.integration.Messaging
import com.labos.integration.OutboundMessage
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration

/**
 * Sends a one-time code to a mobile number on a patient's record, by SMS or WhatsApp, in the
 * language they read the notice in (REQ-CONS-003). Entering it back is the evidence a capture
 * records. A patient is sent at most [MAX_CODES] codes an hour.
 */
@Service
internal class SendMobileCheck(
    private val policy: Policy,
    private val patients: Patients,
    private val notices: NoticeRepository,
    private val checks: MobileCheckRepository,
    private val messaging: Messaging,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun send(
        patient: PatientId,
        mobile: String,
        channel: MessageChannel,
        language: String,
    ): MobileCheck {
        policy.require(ConsentPermissions.CAPTURE_CONSENT, Purpose.STATUTORY)
        val number = numberOnRecord(patient, mobile)
        val notice = noticeIn(language)
        val now = clock.nowMicros()
        if (checks.countSentSince(patient, now - LIMIT_WINDOW) >= MAX_CODES) throw TooManyCodes()

        val id = Ids.new()
        val code = OneTimeCode.generate()
        val message =
            messaging.send(
                OutboundMessage(
                    channel = channel,
                    mobile = number.digits,
                    template = TEMPLATE,
                    language = language,
                    parameters =
                        mapOf(
                            "code" to code,
                            "labName" to MessageNames.labName(notice.details.fiduciaryName),
                            "minutes" to OneTimeCode.VALIDITY.toMinutes().toString(),
                        ),
                    sensitive = true,
                ),
            )
        val check =
            MobileCheck(
                id = id,
                patientId = patient,
                channel = channel,
                mobile = number.digits,
                relationship = number.relationship,
                codeHash = OneTimeCode.hash(id, code),
                sentAt = now,
                expiresAt = now + OneTimeCode.VALIDITY,
                failedAttempts = 0,
                verifiedAt = null,
                used = false,
            )
        checks.insert(check, message, ActorContext.current().userId?.value)
        auditLog.record(
            AuditEntry(
                action = "consent.mobile-check.sent",
                entityType = "consent.mobile-check",
                entityId = id,
                purpose = Purpose.STATUTORY,
                detail =
                    mapOf(
                        "patientId" to patient.value,
                        "channel" to channel.code,
                        "relationship" to number.relationship,
                        "messageId" to message.value,
                    ),
            ),
        )
        return check
    }

    private fun numberOnRecord(
        patient: PatientId,
        mobile: String,
    ): PatientMobile {
        val onRecord = patients.mobiles(patient) ?: throw ResourceNotFound("patient")
        return onRecord.firstOrNull { it.digits == mobile } ?: throw MobileNotOnRecord()
    }

    /** The lab's latest notice, when it is published in [language]. */
    private fun noticeIn(language: String): NoticeVersion {
        val notice = notices.latestVersion(PatientNotice.TEMPLATE) ?: throw NoticeNotPublished()
        if (language !in notice.languages) throw InvalidCapture(listOf(FieldError("language", "Unknown")))
        return notice
    }

    private companion object {
        const val TEMPLATE = "consent.mobile-check"
        const val MAX_CODES = 5
        val LIMIT_WINDOW: Duration = Duration.ofHours(1)
    }
}
