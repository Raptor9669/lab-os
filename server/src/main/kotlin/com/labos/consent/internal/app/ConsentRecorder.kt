package com.labos.consent.internal.app

import com.labos.consent.events.ConsentGiven
import com.labos.consent.events.ConsentWithdrawn
import com.labos.consent.internal.db.CaptureRepository
import com.labos.consent.internal.db.NoticeRepository
import com.labos.consent.internal.domain.Capture
import com.labos.consent.internal.domain.CaptureChannel
import com.labos.consent.internal.domain.CodeUsed
import com.labos.consent.internal.domain.ConsentEnd
import com.labos.consent.internal.domain.Guardian
import com.labos.consent.internal.domain.InvalidCapture
import com.labos.consent.internal.domain.MobileCheck
import com.labos.consent.internal.domain.NoticeNotPublished
import com.labos.consent.internal.domain.NoticeVersion
import com.labos.consent.internal.domain.NoticeVersionRef
import com.labos.consent.internal.domain.NoticeVersionSuperseded
import com.labos.consent.internal.domain.PatientNotice
import com.labos.consent.internal.domain.PurposeChoice
import com.labos.identity.PatientId
import com.labos.integration.MessageNames
import com.labos.integration.Messaging
import com.labos.integration.OutboundMessage
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.FieldError
import com.labos.platform.IST
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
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
    /** The parent or guardian who chose for the patient, by name; null when the patient chose (ADR-132). */
    val guardianName: String? = null,
) {
    override fun toString(): String = "ConsentChoices(noticeVersion=$noticeVersion, language=$language, purposes=$purposes)"
}

/**
 * Records a capture, for the use cases that take consent at the desk and on the patient's own
 * phone (REQ-CONS-003, REQ-CONS-004). It runs in the calling use case's transaction, after the use
 * case has checked its permission and the code, and records the audit event.
 *
 * Each purpose the patient ticks opens a consent record, superseding their earlier one; each they
 * leave unticked ends any consent they had given to it. They are sent a receipt, with a link to
 * their privacy page (ADR-032).
 */
@Component
internal class ConsentRecorder(
    private val notices: NoticeRepository,
    private val captures: CaptureRepository,
    private val guardians: Guardians,
    private val privacyLinks: PrivacyLinks,
    private val messaging: Messaging,
    private val events: ApplicationEventPublisher,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** The latest notice version, when [choices] were made on it and fit it. */
    fun noticeFor(choices: ConsentChoices): NoticeVersion {
        val notice = notices.latestVersion(PatientNotice.TEMPLATE) ?: throw NoticeNotPublished()
        if (choices.noticeVersion != notice.number) throw NoticeVersionSuperseded()
        problemsIn(choices, notice).takeIf { it.isNotEmpty() }?.let { throw InvalidCapture(it) }
        return notice
    }

    /**
     * Records [choices] for [patient] on [notice], vouched for by [check], through [channel]; through
     * [invitation] on the patient's own phone, or at the desk when it is null. For a patient who may
     * be under 18, a parent or guardian chose, and [check] went to their number.
     */
    fun record(
        patient: PatientId,
        choices: ConsentChoices,
        notice: NoticeVersion,
        check: MobileCheck,
        channel: CaptureChannel,
        invitation: UUID?,
    ): Capture {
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
                invitationId = invitation,
                guardian = Guardian.choosing(guardians.neededFor(patient), choices.guardianName, check.relationship),
            )
        // One capture at a time for a patient, so two can't both open a record for one purpose.
        captures.lockPatient(patient)
        if (!captures.insert(capture)) throw CodeUsed()
        val withdrawn = openRecords(capture)
        sendReceipt(capture, check, notice)
        publish(capture, withdrawn)
        auditLog.record(
            AuditEntry(
                action = "consent.capture.recorded",
                entityType = "consent.capture",
                entityId = capture.id,
                purpose = Purpose.STATUTORY,
                detail =
                    buildMap {
                        put("patientId", patient.value)
                        put("noticeVersionId", notice.id)
                        put("noticeVersion", notice.number)
                        put("language", capture.language)
                        put("channel", channel.code)
                        put("mobileCheckId", check.id)
                        put("given", capture.given.joinToString(","))
                        put("declined", capture.declined.joinToString(","))
                        invitation?.let { put("invitationId", it) }
                        capture.guardian?.let { put("guardian", it.relationship) }
                    },
            ),
        )
        return capture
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
    private fun openRecords(capture: Capture): List<String> =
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
                recipient = check.mobile,
                template = RECEIPT,
                language = capture.language,
                parameters =
                    mapOf(
                        "labName" to MessageNames.labName(notice.details.fiduciaryName),
                        "date" to DATE.format(capture.capturedAt.atZone(IST)),
                        "link" to privacyLinks.issue(capture.patientId),
                    ),
                // The link is the patient's credential, so the outbox forgets it once it is sent.
                sensitive = true,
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
            events.publishEvent(ConsentWithdrawn(Ids.new(), tenant, capture.capturedAt, capture.patientId, capture.id, null, withdrawn))
        }
    }

    private companion object {
        const val RECEIPT = "consent.receipt"
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy")
    }
}
