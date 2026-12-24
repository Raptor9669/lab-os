package com.labos.consent.internal.app

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.db.CaptureRepository
import com.labos.consent.internal.db.InvitationRepository
import com.labos.consent.internal.db.NoticeRepository
import com.labos.consent.internal.domain.Guardian
import com.labos.consent.internal.domain.GuardianNumberNeeded
import com.labos.consent.internal.domain.InvalidInvitation
import com.labos.consent.internal.domain.Invitation
import com.labos.consent.internal.domain.InvitationChannel
import com.labos.consent.internal.domain.InvitationEnd
import com.labos.consent.internal.domain.MobileNotOnRecord
import com.labos.consent.internal.domain.NoMobileOnRecord
import com.labos.consent.internal.domain.NoticeNotPublished
import com.labos.consent.internal.domain.NoticeVersion
import com.labos.consent.internal.domain.PatientNotice
import com.labos.consent.internal.domain.SentLink
import com.labos.identity.PatientId
import com.labos.identity.PatientMobile
import com.labos.identity.Patients
import com.labos.integration.MessageChannel
import com.labos.integration.MessageId
import com.labos.integration.MessageNames
import com.labos.integration.Messaging
import com.labos.integration.OutboundMessage
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.FieldError
import com.labos.platform.IST
import com.labos.platform.Ids
import com.labos.platform.PatientLinkToken
import com.labos.platform.PatientPages
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.format.DateTimeFormatter

/** A new invitation, and its link: for the desk to show as a QR code, or already sent by message. */
internal data class IssuedInvitation(
    val invitation: Invitation,
    val link: String,
) {
    override fun toString(): String = "IssuedInvitation(invitation=$invitation)"
}

/**
 * Invites a patient to read the lab's notice and choose on their own phone (REQ-CONS-004,
 * ADR-031): by a QR code the desk shows, or by a link sent by SMS or WhatsApp to a number on their
 * record. Only the newest invitation works: issuing one closes the patient's open one. A child's
 * goes to a parent or guardian, whose number the record must have (ADR-132).
 */
@Service
internal class InvitePatient(
    private val policy: Policy,
    private val patients: Patients,
    private val notices: NoticeRepository,
    private val invitations: InvitationRepository,
    private val captures: CaptureRepository,
    private val guardians: Guardians,
    private val messaging: Messaging,
    private val pages: PatientPages,
    private val links: InvitationLinks,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** An invitation for the desk to show as a QR code, for a patient at the counter. */
    @Transactional
    fun byQrCode(patient: PatientId): IssuedInvitation {
        policy.require(ConsentPermissions.CAPTURE_CONSENT, Purpose.STATUTORY)
        val mobiles = mobilesOf(patient)
        if (mobiles.none { Guardian.holds(it.relationship) } && guardians.neededFor(patient)) throw GuardianNumberNeeded()
        publishedNotice()
        return issue(patient, InvitationChannel.QR, delivery = null)
    }

    /** An invitation sent by [channel] to [mobile] on [patient]'s record, in [language]. */
    @Transactional
    fun byMessage(
        patient: PatientId,
        mobile: String,
        channel: MessageChannel,
        language: String,
    ): IssuedInvitation {
        policy.require(ConsentPermissions.CAPTURE_CONSENT, Purpose.STATUTORY)
        val number = mobilesOf(patient).firstOrNull { it.digits == mobile } ?: throw MobileNotOnRecord()
        guardians.requireConfirming(patient, number)
        val notice = publishedNotice()
        if (language !in notice.languages) throw InvalidInvitation(listOf(FieldError("language", "Unknown")))
        return issue(patient, InvitationChannel.WEB, Delivery(number, channel, language, notice))
    }

    /** Issues an invitation through [channel], sending its link as [delivery] says, if it says. */
    private fun issue(
        patient: PatientId,
        channel: InvitationChannel,
        delivery: Delivery?,
    ): IssuedInvitation {
        val now = clock.nowMicros()
        val token = PatientLinkToken.issue(TenantContext.current())
        val link = pages.link(links, token)
        val invitation =
            Invitation(
                id = Ids.new(),
                patientId = patient,
                channel = channel,
                sentTo = delivery?.let { SentLink(it.number.digits, it.number.relationship, it.channel) },
                issuedAt = now,
                issuedBy = requireNotNull(ActorContext.current().userId) { "Only staff invite patients" }.value,
                expiresAt = now + channel.lifetime,
                closedAt = null,
                closedReason = null,
            )
        val message = delivery?.let { send(it, link, invitation) }
        // One invitation at a time for a patient, alongside their captures.
        captures.lockPatient(patient)
        invitations.closeOpen(patient, now, InvitationEnd.REPLACED)
        invitations.insert(invitation, token.hash, message)
        auditLog.record(
            AuditEntry(
                action = "consent.invitation.issued",
                entityType = "consent.invitation",
                entityId = invitation.id,
                purpose = Purpose.STATUTORY,
                detail =
                    buildMap {
                        put("patientId", patient.value)
                        put("channel", channel.code)
                        put("expiresAt", invitation.expiresAt.toString())
                        invitation.sentTo?.let { sentTo ->
                            put("messageChannel", sentTo.channel.code)
                            put("relationship", sentTo.relationship)
                        }
                        message?.let { put("messageId", it.value) }
                    },
            ),
        )
        return IssuedInvitation(invitation, link)
    }

    private fun send(
        delivery: Delivery,
        link: String,
        invitation: Invitation,
    ): MessageId =
        messaging.send(
            OutboundMessage(
                channel = delivery.channel,
                recipient = delivery.number.digits,
                template = TEMPLATE,
                language = delivery.language,
                parameters =
                    mapOf(
                        "labName" to MessageNames.labName(delivery.notice.details.fiduciaryName),
                        "link" to link,
                        "date" to DATE.format(invitation.expiresAt.atZone(IST)),
                    ),
                // The link is the patient's credential, so the outbox forgets it once it is sent.
                sensitive = true,
            ),
        )

    /** Where and how a link goes by message. */
    private data class Delivery(
        val number: PatientMobile,
        val channel: MessageChannel,
        val language: String,
        val notice: NoticeVersion,
    )

    /** The numbers on [patient]'s record; a code can confirm their choices only if there is one. */
    private fun mobilesOf(patient: PatientId): List<PatientMobile> {
        val mobiles = patients.mobiles(patient) ?: throw ResourceNotFound("patient")
        if (mobiles.isEmpty()) throw NoMobileOnRecord()
        return mobiles
    }

    private fun publishedNotice(): NoticeVersion = notices.latestVersion(PatientNotice.TEMPLATE) ?: throw NoticeNotPublished()

    private companion object {
        const val TEMPLATE = "consent.invitation"
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy")
    }
}
