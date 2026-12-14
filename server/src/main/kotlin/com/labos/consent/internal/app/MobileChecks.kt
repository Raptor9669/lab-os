package com.labos.consent.internal.app

import com.labos.consent.internal.db.MobileCheckRepository
import com.labos.consent.internal.db.NoticeRepository
import com.labos.consent.internal.domain.CodeAttempt
import com.labos.consent.internal.domain.CodeExpired
import com.labos.consent.internal.domain.CodeLocked
import com.labos.consent.internal.domain.CodeScope
import com.labos.consent.internal.domain.CodeUsed
import com.labos.consent.internal.domain.InvalidCapture
import com.labos.consent.internal.domain.MessageNames
import com.labos.consent.internal.domain.MobileCheck
import com.labos.consent.internal.domain.NoticeNotPublished
import com.labos.consent.internal.domain.NoticeVersion
import com.labos.consent.internal.domain.OneTimeCode
import com.labos.consent.internal.domain.PatientNotice
import com.labos.consent.internal.domain.TooManyCodes
import com.labos.consent.internal.domain.WrongCode
import com.labos.identity.PatientId
import com.labos.identity.PatientMobile
import com.labos.integration.MessageChannel
import com.labos.integration.Messaging
import com.labos.integration.OutboundMessage
import com.labos.platform.ActorContext
import com.labos.platform.ApplicationProblem
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.util.UUID

/**
 * One-time codes, for the use cases that send and check them at the desk and on the patient's own
 * phone (REQ-CONS-003, REQ-CONS-004). It runs in the calling use case's transaction, after the use
 * case has checked its permission, and records the audit event for what it does.
 *
 * A code sent through an invitation confirms choices made through that invitation only, and a
 * code the desk sent only choices made at the desk: each capture's evidence is a code asked for
 * the same way.
 */
@Component
internal class MobileChecks(
    private val notices: NoticeRepository,
    private val checks: MobileCheckRepository,
    private val messaging: Messaging,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** The lab's latest notice, when it is published in [language]. */
    fun noticeIn(language: String): NoticeVersion {
        val notice = notices.latestVersion(PatientNotice.TEMPLATE) ?: throw NoticeNotPublished()
        if (language !in notice.languages) throw InvalidCapture(listOf(FieldError("language", "Unknown")))
        return notice
    }

    /**
     * Sends a code to [number] on [patient]'s record by [channel], in [language], from the lab
     * that published [notice], where [scope] says it was asked for. A patient is sent at most
     * [MAX_CODES] codes an hour, however they asked.
     */
    fun send(
        patient: PatientId,
        number: PatientMobile,
        channel: MessageChannel,
        language: String,
        notice: NoticeVersion,
        scope: CodeScope,
    ): MobileCheck {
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
                invitationId = (scope as? CodeScope.Invitation)?.id,
                privacyLinkId = (scope as? CodeScope.PrivacyPage)?.linkId,
            )
        checks.insert(check, message, ActorContext.current().userId?.value)
        auditLog.record(
            AuditEntry(
                action = "consent.mobile-check.sent",
                entityType = "consent.mobile-check",
                entityId = id,
                purpose = Purpose.STATUTORY,
                detail =
                    buildMap {
                        put("patientId", patient.value)
                        put("channel", channel.code)
                        put("relationship", number.relationship)
                        put("messageId", message.value)
                        check.invitationId?.let { put("invitationId", it) }
                        check.privacyLinkId?.let { put("privacyLinkId", it) }
                    },
            ),
        )
        return check
    }

    /**
     * Checks [code] against [patient]'s check [checkId], asked for in [scope], counting a
     * wrong one against the check's tries. Throws when the code doesn't confirm anything; the caller
     * runs it in a transaction of its own, which commits a wrong try.
     */
    fun attempt(
        patient: PatientId,
        checkId: UUID,
        code: String,
        scope: CodeScope,
    ) {
        val check = checks.findForUpdate(checkId)?.takeIf { it.belongsTo(patient, scope) } ?: throw ResourceNotFound(ENTITY)
        val now = clock.nowMicros()
        val refusal: ApplicationProblem? =
            when (check.attempt(code, now)) {
                CodeAttempt.RIGHT -> null.also { checks.markVerified(check.id, now) }

                CodeAttempt.WRONG -> WrongCode().also { checks.recordFailedAttempt(check.id) }

                CodeAttempt.LOCKED -> CodeLocked()

                CodeAttempt.EXPIRED -> CodeExpired()

                // A retried capture: its idempotency key, or its invitation, replays or refuses it.
                CodeAttempt.USED -> null
            }
        refusal?.let { throw it }
    }

    /** [patient]'s check [checkId], asked for in [scope], when [code] was accepted and nothing cites it yet. */
    fun vouching(
        patient: PatientId,
        checkId: UUID,
        code: String,
        scope: CodeScope,
    ): MobileCheck {
        val check = checks.find(checkId)?.takeIf { it.belongsTo(patient, scope) } ?: throw ResourceNotFound(ENTITY)
        if (check.used) throw CodeUsed()
        if (check.verifiedAt == null || !OneTimeCode.matches(check.id, code, check.codeHash)) throw WrongCode()
        return check
    }

    /** [patient]'s check [checkId], asked for in [scope], while nothing cites it. */
    fun unused(
        patient: PatientId,
        checkId: UUID,
        scope: CodeScope,
    ): MobileCheck? = checks.find(checkId)?.takeIf { it.belongsTo(patient, scope) && !it.used }

    private fun MobileCheck.belongsTo(
        patient: PatientId,
        scope: CodeScope,
    ): Boolean = patientId == patient && this.scope == scope

    private companion object {
        const val TEMPLATE = "consent.mobile-check"
        const val ENTITY = "consent.mobile-check"
        const val MAX_CODES = 5
        val LIMIT_WINDOW: Duration = Duration.ofHours(1)
    }
}
