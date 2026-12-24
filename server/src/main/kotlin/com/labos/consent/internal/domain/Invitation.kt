package com.labos.consent.internal.domain

import com.labos.identity.PatientId
import com.labos.integration.MessageChannel
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** How the desk invited a patient to choose on their own phone (ADR-031). */
internal enum class InvitationChannel(
    val code: String,
    /** The channel the patient's capture records. */
    val captureChannel: CaptureChannel,
    /** How long the link works. */
    val lifetime: Duration,
) {
    /** A QR code on the desk's screen, for a patient at the counter. */
    QR("qr", CaptureChannel.QR, Duration.ofMinutes(30)),

    /** A link sent by SMS or WhatsApp to a number on the patient's record. */
    WEB("web", CaptureChannel.WEB, Duration.ofDays(7)),
    ;

    companion object {
        fun fromCode(code: String): InvitationChannel = entries.first { it.code == code }
    }
}

/** Why an invitation closed. */
internal enum class InvitationEnd(
    val code: String,
) {
    /** The patient recorded their choices through it. */
    ANSWERED("answered"),

    /** The desk invited the patient again, so only the newer link works. */
    REPLACED("replaced"),

    /** A number left the patient's record, and the link may have gone to it (ADR-140). */
    NUMBER_REMOVED("number-removed"),
    ;

    companion object {
        fun fromCode(code: String): InvitationEnd = entries.first { it.code == code }
    }
}

/** Where an invitation stands, as the desk sees it. */
internal enum class InvitationStatus(
    val code: String,
) {
    OPEN("open"),
    ANSWERED("answered"),
    REPLACED("replaced"),
    EXPIRED("expired"),
}

/** Where a link sent by message went. Its string form shows the last four digits only. */
internal data class SentLink(
    val mobile: String,
    val relationship: String,
    val channel: MessageChannel,
) {
    val mobileLastFour: String get() = mobile.takeLast(LAST_DIGITS)

    override fun toString(): String = "SentLink(mobile=******$mobileLastFour, relationship=$relationship, channel=$channel)"

    private companion object {
        const val LAST_DIGITS = 4
    }
}

/**
 * The desk's invitation to a patient to read the lab's notice and choose on their own phone
 * (REQ-CONS-004, ADR-031). Its link's token is the patient's credential; only the token's hash is
 * kept. It backs one capture.
 */
internal data class Invitation(
    val id: UUID,
    val patientId: PatientId,
    val channel: InvitationChannel,
    /** Where the link went, for one sent by message; null for a QR code. */
    val sentTo: SentLink?,
    val issuedAt: Instant,
    /** The member of staff who invited the patient. */
    val issuedBy: UUID,
    val expiresAt: Instant,
    val closedAt: Instant?,
    val closedReason: InvitationEnd?,
) {
    init {
        require((channel == InvitationChannel.WEB) == (sentTo != null)) { "Only a link sent by message has a number it went to" }
        require((closedAt == null) == (closedReason == null)) { "An invitation closes with a reason" }
    }

    /** Whether the patient can still choose through it at [now]. */
    fun isOpen(now: Instant): Boolean = closedAt == null && now.isBefore(expiresAt)

    /**
     * Whether its link still opens at [now]: while it is open, and once answered, to show what was
     * recorded, until it would have expired.
     */
    fun opensAt(now: Instant): Boolean = (closedAt == null || closedReason == InvitationEnd.ANSWERED) && now.isBefore(expiresAt)

    fun statusAt(now: Instant): InvitationStatus =
        when {
            closedReason == InvitationEnd.ANSWERED -> InvitationStatus.ANSWERED
            closedReason == InvitationEnd.REPLACED -> InvitationStatus.REPLACED
            closedReason == InvitationEnd.NUMBER_REMOVED || !now.isBefore(expiresAt) -> InvitationStatus.EXPIRED
            else -> InvitationStatus.OPEN
        }
}

/** An invitation as the desk follows it: where it stands, and the capture that answered it. */
internal data class InvitationState(
    val invitation: Invitation,
    val status: InvitationStatus,
    val capture: Capture?,
)
