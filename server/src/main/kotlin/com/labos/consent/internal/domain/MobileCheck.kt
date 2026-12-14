package com.labos.consent.internal.domain

import com.labos.identity.PatientId
import com.labos.integration.MessageChannel
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.util.HexFormat
import java.util.UUID

/**
 * A one-time code sent to a mobile number on a patient's record: the evidence that the patient,
 * or whoever holds that number for them, made the choices a capture records (REQ-CONS-003). Its
 * string form shows the last four digits of the number only.
 */
internal data class MobileCheck(
    val id: UUID,
    val patientId: PatientId,
    val channel: MessageChannel,
    val mobile: String,
    /** Whose number it is, such as `self` or `parent`, as the patient's record has it. */
    val relationship: String,
    val codeHash: String,
    val sentAt: Instant,
    val expiresAt: Instant,
    val failedAttempts: Int,
    val verifiedAt: Instant?,
    /** Whether a capture or a rights request cites it already: each code backs one of them (ADR-033). */
    val used: Boolean,
    /** The invitation the patient asked for it through, on their own phone; null for a code the desk sent. */
    val invitationId: UUID?,
    /** The privacy link the patient asked for it through (ADR-033). */
    val privacyLinkId: UUID? = null,
) {
    init {
        require(invitationId == null || privacyLinkId == null) { "A code is asked for in one place" }
    }

    /** Where the code was asked for, which is the only place it confirms anything. */
    val scope: CodeScope
        get() =
            when {
                invitationId != null -> CodeScope.Invitation(invitationId)
                privacyLinkId != null -> CodeScope.PrivacyPage(privacyLinkId)
                else -> CodeScope.Desk
            }

    val mobileLastFour: String get() = mobile.takeLast(LAST_DIGITS)

    /** What entering [code] at [now] amounts to. */
    fun attempt(
        code: String,
        now: Instant,
    ): CodeAttempt =
        when {
            used -> CodeAttempt.USED
            !now.isBefore(expiresAt) -> CodeAttempt.EXPIRED
            failedAttempts >= OneTimeCode.MAX_FAILED_ATTEMPTS -> CodeAttempt.LOCKED
            OneTimeCode.matches(id, code, codeHash) -> CodeAttempt.RIGHT
            else -> CodeAttempt.WRONG
        }

    override fun toString(): String = "MobileCheck(id=$id, patientId=$patientId, channel=$channel, mobile=******$mobileLastFour)"

    private companion object {
        const val LAST_DIGITS = 4
    }
}

internal enum class CodeAttempt {
    RIGHT,
    WRONG,

    /** Too many wrong codes: a new code is needed. */
    LOCKED,
    EXPIRED,

    /** A capture cites the check already. */
    USED,
}

/**
 * Six-digit codes, valid for ten minutes, with five tries (implementation guide §8.7, §15). Only
 * a hash is kept: SHA-256 of the check's ID and the code, so the same code on two checks hashes
 * differently. A short-lived, single-use code needs nothing slower.
 */
internal object OneTimeCode {
    const val DIGITS = 6
    const val MAX_FAILED_ATTEMPTS = 5
    val VALIDITY: Duration = Duration.ofMinutes(10)
    val FORMAT = Regex("^[0-9]{6}$")
    private const val BOUND = 1_000_000
    private val random = SecureRandom()

    fun generate(): String = random.nextInt(BOUND).toString().padStart(DIGITS, '0')

    fun hash(
        checkId: UUID,
        code: String,
    ): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest("$checkId:$code".toByteArray()))

    /** Whether [code] is the one [hash] was made from, compared in constant time. */
    fun matches(
        checkId: UUID,
        code: String,
        hash: String,
    ): Boolean = MessageDigest.isEqual(hash(checkId, code).toByteArray(), hash.toByteArray())
}

/** Where a code was asked for: at the desk, through an invitation, or on the privacy page (ADR-033). */
internal sealed interface CodeScope {
    /** A member of staff sent it, at the desk. */
    data object Desk : CodeScope

    data class Invitation(
        val id: UUID,
    ) : CodeScope

    data class PrivacyPage(
        val linkId: UUID,
    ) : CodeScope
}
