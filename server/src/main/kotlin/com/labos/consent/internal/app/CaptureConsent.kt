package com.labos.consent.internal.app

import com.labos.consent.events.ConsentGiven
import com.labos.consent.events.ConsentWithdrawn
import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.db.CaptureRepository
import com.labos.consent.internal.db.MobileCheckRepository
import com.labos.consent.internal.db.NoticeRepository
import com.labos.consent.internal.domain.Capture
import com.labos.consent.internal.domain.CaptureChannel
import com.labos.consent.internal.domain.CodeAttempt
import com.labos.consent.internal.domain.CodeExpired
import com.labos.consent.internal.domain.CodeLocked
import com.labos.consent.internal.domain.CodeUsed
import com.labos.consent.internal.domain.ConsentEnd
import com.labos.consent.internal.domain.InvalidCapture
import com.labos.consent.internal.domain.MessageNames
import com.labos.consent.internal.domain.MobileCheck
import com.labos.consent.internal.domain.NoticeNotPublished
import com.labos.consent.internal.domain.NoticeVersion
import com.labos.consent.internal.domain.NoticeVersionRef
import com.labos.consent.internal.domain.NoticeVersionSuperseded
import com.labos.consent.internal.domain.OneTimeCode
import com.labos.consent.internal.domain.PatientNotice
import com.labos.consent.internal.domain.PurposeChoice
import com.labos.consent.internal.domain.WrongCode
import com.labos.identity.PatientId
import com.labos.integration.Messaging
import com.labos.integration.OutboundMessage
import com.labos.platform.ActorContext
import com.labos.platform.ApplicationProblem
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.FieldError
import com.labos.platform.IST
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.format.DateTimeFormatter
import java.util.UUID

/** What a patient chose on the notice they were shown, and the code that vouches for it. */
internal data class ConsentChoices(
    /** The number of the notice version the patient read. */
    val noticeVersion: Int,
    val language: String,
    /** The purposes the patient ticked; the notice's other purposes are declined. */
    val purposes: List<String>,
    val mobileCheckId: UUID,
    val code: String,
) {
    override fun toString(): String = "ConsentChoices(noticeVersion=$noticeVersion, language=$language, purposes=$purposes)"
}

/**
 * Records a patient's consent, purpose by purpose, against the exact notice version they read
 * (REQ-CONS-003). Each purpose they tick opens a consent record, superseding their earlier one;
 * each they leave unticked ends any consent they had given to it. They are sent a receipt.
 */
@Service
internal class CaptureConsent(
    private val policy: Policy,
    private val notices: NoticeRepository,
    private val checks: MobileCheckRepository,
    private val captures: CaptureRepository,
    private val messaging: Messaging,
    private val events: ApplicationEventPublisher,
    private val auditLog: AuditLog,
    private val clock: Clock,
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
        val check =
            checks.findForUpdate(mobileCheckId)?.takeIf { it.patientId == patient } ?: throw ResourceNotFound("consent.mobile-check")
        val now = clock.nowMicros()
        val refusal: ApplicationProblem? =
            when (check.attempt(code, now)) {
                CodeAttempt.RIGHT -> null.also { checks.markVerified(check.id, now) }

                CodeAttempt.WRONG -> WrongCode().also { checks.recordFailedAttempt(check.id) }

                CodeAttempt.LOCKED -> CodeLocked()

                CodeAttempt.EXPIRED -> CodeExpired()

                // A retried capture: the capture's idempotency key replays its response, or it is refused.
                CodeAttempt.USED -> null
            }
        refusal?.let { throw it }
    }

    /** Records [choices] for [patient] as a capture through [channel], once [checkCode] has accepted the code. */
    @Transactional
    fun capture(
        patient: PatientId,
        choices: ConsentChoices,
        channel: CaptureChannel,
    ): Capture {
        policy.require(ConsentPermissions.CAPTURE_CONSENT, Purpose.STATUTORY)
        val notice = noticeFor(choices)
        val check = checkVouchingFor(patient, choices)
        val capture =
            Capture(
                id = Ids.new(),
                patientId = patient,
                notice = NoticeVersionRef(notice.id, notice.number),
                language = choices.language,
                channel = channel,
                mobileCheckId = check.id,
                mobileLastFour = check.mobileLastFour,
                capturedAt = clock.nowMicros(),
                capturedBy = ActorContext.current().userId?.value,
                choices = notice.purposes.map { PurposeChoice(it, it in choices.purposes) },
            )
        // One capture at a time for a patient, so two can't both open a record for one purpose.
        captures.lockPatient(patient)
        if (!captures.insert(capture)) throw CodeUsed()
        val withdrawn = record(capture)
        sendReceipt(capture, check, notice)
        publish(capture, withdrawn)
        auditLog.record(
            AuditEntry(
                action = "consent.capture.recorded",
                entityType = "consent.capture",
                entityId = capture.id,
                purpose = Purpose.STATUTORY,
                detail =
                    mapOf(
                        "patientId" to patient.value,
                        "noticeVersionId" to notice.id,
                        "noticeVersion" to notice.number,
                        "language" to capture.language,
                        "channel" to channel.code,
                        "mobileCheckId" to check.id,
                        "given" to capture.given.joinToString(","),
                        "declined" to capture.declined.joinToString(","),
                    ),
            ),
        )
        return capture
    }

    /** The latest notice version, when [choices] were made on it and fit it. */
    private fun noticeFor(choices: ConsentChoices): NoticeVersion {
        val notice = notices.latestVersion(PatientNotice.TEMPLATE) ?: throw NoticeNotPublished()
        if (choices.noticeVersion != notice.number) throw NoticeVersionSuperseded()
        problemsIn(choices, notice).takeIf { it.isNotEmpty() }?.let { throw InvalidCapture(it) }
        return notice
    }

    /** The patient's check that [choices] cite, when its code was accepted and no capture cites it yet. */
    private fun checkVouchingFor(
        patient: PatientId,
        choices: ConsentChoices,
    ): MobileCheck {
        val check = checks.find(choices.mobileCheckId)?.takeIf { it.patientId == patient } ?: throw ResourceNotFound("consent.mobile-check")
        if (check.used) throw CodeUsed()
        if (check.verifiedAt == null || !OneTimeCode.matches(check.id, choices.code, check.codeHash)) throw WrongCode()
        return check
    }

    private fun problemsIn(
        choices: ConsentChoices,
        notice: NoticeVersion,
    ): List<FieldError> =
        buildList {
            if (choices.language !in notice.languages) add(FieldError("language", "Unknown"))
            choices.purposes.forEachIndexed { index, purpose ->
                when {
                    purpose !in notice.purposes -> add(FieldError("purposes[$index]", "Unknown"))
                    choices.purposes.indexOf(purpose) < index -> add(FieldError("purposes[$index]", "Duplicate"))
                }
            }
        }

    /**
     * Opens a consent record for each purpose given, ending the patient's earlier one, and ends the
     * earlier record of each purpose left unticked. Returns the purposes so withdrawn.
     */
    private fun record(capture: Capture): List<String> =
        capture.choices.mapNotNull { choice ->
            val earlier = captures.openRecordForUpdate(capture.patientId, choice.purpose)
            if (choice.given) {
                earlier?.let { captures.endRecord(it, capture.capturedAt, ConsentEnd.SUPERSEDED, capture.id) }
                captures.insertRecord(capture.patientId, choice.purpose, capture.id, capture.capturedAt)
                null
            } else {
                earlier?.let {
                    captures.endRecord(it, capture.capturedAt, ConsentEnd.WITHDRAWN, capture.id)
                    choice.purpose
                }
            }
        }

    private fun sendReceipt(
        capture: Capture,
        check: MobileCheck,
        notice: NoticeVersion,
    ) {
        messaging.send(
            OutboundMessage(
                channel = check.channel,
                mobile = check.mobile,
                template = RECEIPT,
                language = capture.language,
                parameters =
                    mapOf(
                        "labName" to MessageNames.labName(notice.details.fiduciaryName),
                        "date" to DATE.format(capture.capturedAt.atZone(IST)),
                        "phone" to notice.details.contactPhone,
                    ),
            ),
        )
    }

    private fun publish(
        capture: Capture,
        withdrawn: List<String>,
    ) {
        val tenant = TenantContext.current()
        if (capture.given.isNotEmpty()) {
            events.publishEvent(ConsentGiven(Ids.new(), tenant, capture.capturedAt, capture.patientId, capture.id, capture.given))
        }
        if (withdrawn.isNotEmpty()) {
            events.publishEvent(ConsentWithdrawn(Ids.new(), tenant, capture.capturedAt, capture.patientId, capture.id, withdrawn))
        }
    }

    private companion object {
        const val RECEIPT = "consent.receipt"
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy")
    }
}
