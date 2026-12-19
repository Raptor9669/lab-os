package com.labos.specimen.internal.app

import com.labos.consent.ConsentPurposes
import com.labos.consent.Consents
import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.integration.MessageChannel
import com.labos.integration.MessageNames
import com.labos.integration.Messaging
import com.labos.integration.OutboundMessage
import com.labos.orders.Visits
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.IST
import com.labos.platform.Labs
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.Sites
import com.labos.platform.nowMicros
import com.labos.specimen.SpecimenId
import com.labos.specimen.internal.SpecimenFeatures
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.db.RejectionRepository
import com.labos.specimen.internal.db.SpecimenRepository
import com.labos.specimen.internal.domain.PatientNotReachable
import com.labos.specimen.internal.domain.RecollectionMessage
import com.labos.specimen.internal.domain.RecollectionSettled
import com.labos.specimen.internal.domain.RecollectionStatus
import com.labos.specimen.internal.domain.Specimen
import com.labos.specimen.internal.domain.Step
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.format.DateTimeFormatter

/**
 * Sends a patient the one message that asks them back for a new sample, from a rejected sample's
 * open recollection task (REQ-SPEC-013, ADR-087). The desk chooses to send it; nothing sends it on
 * its own.
 */
@Service
internal class RecollectionMessages(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val specimens: SpecimenRepository,
    private val rejections: RejectionRepository,
    private val visits: Visits,
    private val patients: Patients,
    private val consents: Consents,
    private val sites: Sites,
    private val labs: Labs,
    private val messaging: Messaging,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /**
     * Sends rejected sample [id]'s patient the recollection message, by WhatsApp when they agreed to
     * reports by WhatsApp, otherwise by SMS when they agreed to reports by SMS. A task that has sent
     * its message stays as it is, so asking again sends nothing more.
     *
     * @throws RecollectionSettled if the task is recollected or closed.
     * @throws PatientNotReachable if the patient has no mobile number, or agreed to neither channel.
     */
    @Transactional
    fun send(id: SpecimenId): Specimen {
        entitlements.require(SpecimenFeatures.SAMPLES)
        policy.require(SpecimenPermissions.MAKE_LABELS, Purpose.CARE)
        val rejected =
            specimens.lockAndFind(id)?.takeIf { policy.allows(SpecimenPermissions.MAKE_LABELS, it.siteId) }
                ?: throw ResourceNotFound("sample")
        val rejection = rejected.rejection ?: throw ResourceNotFound("sample")
        if (rejection.message != null) return rejected
        if (rejection.task != RecollectionStatus.OPEN) throw RecollectionSettled()
        val patient = checkNotNull(visits.find(rejected.visitId)) { "No visit ${rejected.visitId}" }.patientId
        val (channel, mobile) = reach(patient) ?: throw PatientNotReachable()
        val messageId = messaging.send(message(rejected, patient, channel, mobile))
        val messaged =
            rejection.copy(
                message = RecollectionMessage(channel.code, messageId.value, Step(clock.nowMicros(), ActorContext.current().userId)),
            )
        rejections.messaged(messaged)
        auditLog.record(
            AuditEntry(
                "specimen.recollection.messaged",
                "specimen.specimen",
                rejected.id.value,
                Purpose.CARE,
                detail = mapOf("sampleId" to rejected.sampleId.value, "channel" to channel.code),
            ),
        )
        return rejected.copy(rejection = messaged)
    }

    /** The channel the patient agreed to and the mobile number to send to, if both exist. */
    private fun reach(patient: PatientId): Pair<MessageChannel, String>? {
        val channel = channelFor(patient) ?: return null
        val mobile = mobileOf(patient) ?: return null
        return channel to mobile
    }

    private fun message(
        rejected: Specimen,
        patient: PatientId,
        channel: MessageChannel,
        mobile: String,
    ): OutboundMessage {
        val site = checkNotNull(sites.find(rejected.siteId)) { "No site ${rejected.siteId}" }
        val collectedAt = (rejected.collected ?: rejected.labelled).at
        return OutboundMessage(
            channel = channel,
            recipient = mobile,
            template = TEMPLATE,
            language = consents.language(patient)?.takeIf { it in LANGUAGES } ?: LANGUAGES.first(),
            parameters =
                mapOf(
                    "labName" to MessageNames.labName(labs.current().legalName),
                    "date" to DATE.format(collectedAt.atZone(IST)),
                    "siteName" to MessageNames.fit(site.name),
                    "privacy" to consents.privacyLink(patient),
                ),
            sensitive = true,
        )
    }

    /** WhatsApp when the patient agreed to it, otherwise SMS when they agreed to that, otherwise none. */
    private fun channelFor(patient: PatientId): MessageChannel? =
        when {
            consents.has(patient, ConsentPurposes.REPORT_BY_WHATSAPP) -> MessageChannel.WHATSAPP
            consents.has(patient, ConsentPurposes.REPORT_BY_SMS) -> MessageChannel.SMS
            else -> null
        }

    /** The patient's own mobile number, or the first on their record when none is their own. */
    private fun mobileOf(patient: PatientId): String? {
        val mobiles = patients.mobiles(patient).orEmpty()
        return (mobiles.firstOrNull { it.relationship == SELF } ?: mobiles.firstOrNull())?.digits
    }

    private companion object {
        const val TEMPLATE = "specimen.recollection-needed"
        const val SELF = "self"
        val LANGUAGES = listOf("en", "hi")
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy")
    }
}
