package com.labos.consent.internal.domain

import com.labos.identity.PatientId
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Where a patient withdrew consent (ADR-032). */
internal enum class WithdrawalChannel(
    val code: String,
) {
    /** At the lab, recorded by a member of staff. */
    DESK("desk"),

    /** On the privacy page, from a link the lab sent. */
    WEB("web"),
    ;

    companion object {
        fun fromCode(code: String): WithdrawalChannel = entries.first { it.code == code }
    }
}

/** A patient's request to stop [purposes], each of which they had consented to (REQ-CONS-005). */
internal data class Withdrawal(
    val id: UUID,
    val patientId: PatientId,
    val channel: WithdrawalChannel,
    val withdrawnAt: Instant,
    /** The member of staff who recorded it at the desk; null on the privacy page. */
    val withdrawnBy: UUID?,
    /** The privacy link the patient used; null at the desk. */
    val privacyLinkId: UUID?,
    val purposes: List<String>,
) {
    init {
        require(purposes.isNotEmpty()) { "A withdrawal withdraws at least one purpose" }
        require((channel == WithdrawalChannel.DESK) == (withdrawnBy != null)) { "Staff record a withdrawal at the desk, and only there" }
        require((channel == WithdrawalChannel.WEB) == (privacyLinkId != null)) { "A withdrawal on the web is made through a link" }
    }
}

/** A purpose a withdrawal ended, under the notice version it had been given. */
internal data class WithdrawnConsent(
    val purpose: String,
    val withdrawnAt: Instant,
    val noticeVersion: Int,
    /** Whether it was given and withdrawn on another of the person's merged records (ADR-059). */
    val onOtherRecord: Boolean = false,
)

/** A link to the patient's privacy page, sent in a message (ADR-032). Only its token's hash is kept. */
internal data class PrivacyLink(
    val id: UUID,
    val patientId: PatientId,
    val issuedAt: Instant,
    val expiresAt: Instant,
    /** When a number left the patient's record, after which it opens nothing (ADR-140). */
    val closedAt: Instant? = null,
) {
    fun isOpen(now: Instant): Boolean = closedAt == null && now.isBefore(expiresAt)

    companion object {
        /** Long enough that an old message still lets the patient withdraw. */
        val LIFETIME: Duration = Duration.ofDays(365)
    }
}
