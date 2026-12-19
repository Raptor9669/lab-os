package com.labos.saas.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.StateConflict
import com.labos.platform.SupportGrant
import com.labos.platform.SupportScope
import com.labos.platform.UserId
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Where a support session stands, as recorded (ADR-089). */
internal enum class SupportStatus(
    val code: String,
) {
    REQUESTED("requested"),
    APPROVED("approved"),
    REFUSED("refused"),
    WITHDRAWN("withdrawn"),
    ENDED("ended"),
    ;

    companion object {
        fun fromCode(code: String): SupportStatus = entries.first { it.code == code }
    }
}

/** Where a support session stands now: as recorded, with a request past its 24 hours lapsed and a session past its time ended. */
internal enum class SupportState(
    val code: String,
) {
    REQUESTED("requested"),
    LAPSED("lapsed"),
    ACTIVE("active"),
    REFUSED("refused"),
    WITHDRAWN("withdrawn"),
    ENDED("ended"),
}

/** Who ended a session, or withdrew a request: a lab's staff member, an operator, or the system at its end time. */
internal enum class EndedBy(
    val code: String,
) {
    USER("user"),
    OPERATOR("operator"),
    SYSTEM("system"),
    ;

    companion object {
        fun fromCode(code: String): EndedBy = entries.first { it.code == code }
    }
}

/** An operator's request to see one lab, and what became of it (ADR-089). */
internal data class SupportSession(
    val id: UUID,
    val operatorId: UUID,
    val operatorName: String,
    val scope: SupportScope,
    val reason: String,
    val minutes: Int,
    val requestedAt: Instant,
    val status: SupportStatus,
    val decidedAt: Instant? = null,
    val decidedBy: UserId? = null,
    val endsAt: Instant? = null,
    val endedAt: Instant? = null,
    val endedByType: EndedBy? = null,
    val endedBy: UUID? = null,
) {
    fun state(now: Instant): SupportState =
        when (status) {
            SupportStatus.REQUESTED -> if (lapsedAt(now)) SupportState.LAPSED else SupportState.REQUESTED
            SupportStatus.APPROVED -> if (activeAt(now)) SupportState.ACTIVE else SupportState.ENDED
            SupportStatus.REFUSED -> SupportState.REFUSED
            SupportStatus.WITHDRAWN -> SupportState.WITHDRAWN
            SupportStatus.ENDED -> SupportState.ENDED
        }

    fun activeAt(now: Instant): Boolean = status == SupportStatus.APPROVED && endsAt?.let(now::isBefore) == true

    fun lapsedAt(now: Instant): Boolean = status == SupportStatus.REQUESTED && !now.isBefore(requestedAt.plus(SupportRules.DECIDE_WITHIN))

    /** The grant an active session gives its operator. */
    fun grant(): SupportGrant =
        SupportGrant(
            id,
            operatorId,
            operatorName,
            scope,
            checkNotNull(endsAt) {
                "Only an approved session grants access"
            },
        )

    fun approved(
        at: Instant,
        by: UserId,
    ): SupportSession =
        copy(status = SupportStatus.APPROVED, decidedAt = at, decidedBy = by, endsAt = at.plus(Duration.ofMinutes(minutes.toLong())))

    fun refused(
        at: Instant,
        by: UserId,
    ): SupportSession = copy(status = SupportStatus.REFUSED, decidedAt = at, decidedBy = by)

    fun withdrawn(
        at: Instant,
        operator: UUID,
    ): SupportSession = copy(status = SupportStatus.WITHDRAWN, endedAt = at, endedByType = EndedBy.OPERATOR, endedBy = operator)

    fun ended(
        at: Instant,
        type: EndedBy,
        by: UUID?,
    ): SupportSession = copy(status = SupportStatus.ENDED, endedAt = at, endedByType = type, endedBy = by)
}

/** The limits of a support session (guide §8.5, ADR-089). */
internal object SupportRules {
    const val MIN_MINUTES = 15
    const val MAX_MINUTES = 240
    const val MAX_REASON_LENGTH = 500

    /** A request the lab admin hasn't decided by then lapses. */
    val DECIDE_WITHIN: Duration = Duration.ofHours(24)

    /** How long an entry code is good for. */
    val ENTRY_VALID_FOR: Duration = Duration.ofSeconds(60)

    /** [reason] trimmed, and [minutes], checked for a request. */
    fun check(
        reason: String,
        minutes: Int,
    ): String {
        val trimmed = reason.trim()
        val errors =
            listOfNotNull(
                FieldError("reason", "Required").takeIf { trimmed.isEmpty() },
                FieldError("reason", "Size").takeIf { trimmed.length > MAX_REASON_LENGTH },
                FieldError("minutes", "Range").takeIf { minutes !in MIN_MINUTES..MAX_MINUTES },
            )
        if (errors.isNotEmpty()) throw InvalidSupportRequest(errors)
        return trimmed
    }
}

/** A request's reason is blank or too long, or its duration out of range. */
internal class InvalidSupportRequest(
    errors: List<FieldError>,
) : InvalidInput("SAAS_SUPPORT_REQUEST_INVALID", "The support request isn't valid", errors)

/** The request was decided, withdrawn or ended already, another way. */
internal class SupportSessionSettled : StateConflict("SAAS_SUPPORT_SESSION_SETTLED", "The support session was decided or ended already")

/** The request went 24 hours undecided, so it can no longer be approved or refused. */
internal class SupportRequestLapsed : BusinessRuleViolation("SAAS_SUPPORT_REQUEST_LAPSED", "The support request lapsed undecided")

/** The session isn't active: not yet approved, or ended. */
internal class SupportSessionNotActive : BusinessRuleViolation("SAAS_SUPPORT_SESSION_NOT_ACTIVE", "The support session isn't active")
