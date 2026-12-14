package com.labos.consent.internal.app

import com.labos.consent.events.ConsentWithdrawn
import com.labos.consent.internal.db.CaptureRepository
import com.labos.consent.internal.db.MobileCheckRepository
import com.labos.consent.internal.db.NoticeRepository
import com.labos.consent.internal.db.WithdrawalRepository
import com.labos.consent.internal.domain.InvalidWithdrawal
import com.labos.consent.internal.domain.MessageNames
import com.labos.consent.internal.domain.PatientNotice
import com.labos.consent.internal.domain.PrivacyLink
import com.labos.consent.internal.domain.Withdrawal
import com.labos.consent.internal.domain.WithdrawalChannel
import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.integration.MessageId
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

/**
 * Records a withdrawal, for the use cases that take it at the desk and on the privacy page
 * (REQ-CONS-005, ADR-032). It runs in the calling use case's transaction, after the use case has
 * checked its permission, and records the audit event.
 *
 * Each purpose withdrawn must be one the patient consents to now; its consent record ends as
 * withdrawn. The patient is sent a receipt, with a link to their privacy page.
 */
@Component
internal class ConsentWithdrawer(
    private val patients: Patients,
    private val notices: NoticeRepository,
    private val captures: CaptureRepository,
    private val withdrawals: WithdrawalRepository,
    private val mobileChecks: MobileCheckRepository,
    private val privacyLinks: PrivacyLinks,
    private val messaging: Messaging,
    private val events: ApplicationEventPublisher,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /**
     * Withdraws [patient]'s consent to [purposes], through [channel]: through [link] on the privacy
     * page, or at the desk when it is null.
     */
    fun withdraw(
        patient: PatientId,
        purposes: List<String>,
        channel: WithdrawalChannel,
        link: PrivacyLink?,
    ): Withdrawal {
        // One change at a time for a patient, so a capture can't reopen a purpose while it ends.
        captures.lockPatient(patient)
        val records = openRecordsFor(patient, purposes)
        val withdrawal =
            Withdrawal(
                id = Ids.new(),
                patientId = patient,
                channel = channel,
                withdrawnAt = clock.nowMicros(),
                withdrawnBy = ActorContext.current().userId?.value,
                privacyLinkId = link?.id,
                purposes = purposes,
            )
        withdrawals.insert(withdrawal)
        records.forEach { captures.withdrawRecord(it, withdrawal.withdrawnAt, withdrawal.id) }
        val receipt = sendReceipt(withdrawal)
        events.publishEvent(
            ConsentWithdrawn(Ids.new(), TenantContext.current(), withdrawal.withdrawnAt, patient, null, withdrawal.id, purposes),
        )
        auditLog.record(
            AuditEntry(
                action = "consent.withdrawal.recorded",
                entityType = "consent.withdrawal",
                entityId = withdrawal.id,
                purpose = Purpose.STATUTORY,
                detail =
                    buildMap {
                        put("patientId", patient.value)
                        put("channel", channel.code)
                        put("withdrawn", purposes.joinToString(","))
                        link?.let { put("privacyLinkId", it.id) }
                        receipt?.let { put("messageId", it.value) }
                    },
            ),
        )
        return withdrawal
    }

    /** The open consent record of each of [purposes], locked; each must be one [patient] consents to, once. */
    private fun openRecordsFor(
        patient: PatientId,
        purposes: List<String>,
    ): List<UUID> {
        val errors = mutableListOf<FieldError>()
        if (purposes.isEmpty()) errors += FieldError("purposes", "NotEmpty")
        val records =
            purposes.mapIndexedNotNull { index, purpose ->
                if (purposes.indexOf(purpose) < index) {
                    errors += FieldError("purposes[$index]", "Duplicate")
                    null
                } else {
                    captures.openRecordForUpdate(patient, purpose) ?: null.also { errors += FieldError("purposes[$index]", "NotGiven") }
                }
            }
        if (errors.isNotEmpty()) throw InvalidWithdrawal(errors)
        return records
    }

    /**
     * Sends the receipt to the number the patient's latest capture was confirmed with, in the
     * language they read it in, while that number is on their record (ADR-032).
     */
    private fun sendReceipt(withdrawal: Withdrawal): MessageId? {
        val patient = withdrawal.patientId
        val capture = captures.latest(patient) ?: return null
        val notice = notices.latestVersion(PatientNotice.TEMPLATE)
        val onRecord = patients.mobiles(patient).orEmpty().map { it.digits }
        val check = mobileChecks.find(capture.mobileCheckId)?.takeIf { it.mobile in onRecord }
        if (notice == null || check == null) return null
        return messaging.send(
            OutboundMessage(
                channel = check.channel,
                mobile = check.mobile,
                template = RECEIPT,
                language = capture.language,
                parameters =
                    mapOf(
                        "labName" to MessageNames.labName(notice.details.fiduciaryName),
                        "date" to DATE.format(withdrawal.withdrawnAt.atZone(IST)),
                        "link" to privacyLinks.issue(patient),
                    ),
                // The link is the patient's credential, so the outbox forgets it once it is sent.
                sensitive = true,
            ),
        )
    }

    private companion object {
        const val RECEIPT = "consent.withdrawal"
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy")
    }
}
