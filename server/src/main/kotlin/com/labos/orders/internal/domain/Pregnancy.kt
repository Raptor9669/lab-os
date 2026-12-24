package com.labos.orders.internal.domain

import com.labos.orders.VisitId
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.UserId
import java.time.Instant
import java.util.UUID

/** What the desk recorded of a pregnancy at a visit (ADR-110). */
internal data class PregnancyRecord(
    /** Whether the patient is pregnant, as they told the desk; null when it wasn't asked. */
    val pregnant: Boolean?,
    /** The completed weeks on the day of the visit; null when they aren't known. */
    val weeks: Int?,
) {
    /** What is wrong with it, if anything: weeks are only of a pregnancy, and from 1 to 42. */
    fun problems(): List<FieldError> =
        when {
            weeks == null -> emptyList()
            pregnant != true -> listOf(FieldError(WEEKS, "NotAllowed"))
            weeks !in MIN_WEEKS..MAX_WEEKS -> listOf(FieldError(WEEKS, "Range"))
            else -> emptyList()
        }

    companion object {
        const val MIN_WEEKS = 1
        const val MAX_WEEKS = 42

        /** The request's field the weeks come in, for a new visit and a correction alike. */
        const val WEEKS = "gestationWeeks"
    }
}

/** A correction of what a visit records of a pregnancy (ADR-110): what it said before and says now, why, and by whom. */
internal data class PregnancyCorrection(
    val id: UUID,
    val visitId: VisitId,
    val previous: PregnancyRecord,
    val corrected: PregnancyRecord,
    val reason: String,
    val correctedBy: UserId,
    val correctedAt: Instant,
) {
    init {
        require(previous != corrected) { "A correction changes what the visit records" }
        require(reason.isNotBlank() && reason.length <= MAX_REASON) { "A correction has a reason" }
    }

    override fun toString(): String = "PregnancyCorrection($id)"

    companion object {
        const val MAX_REASON = 500
    }
}

/** A correction that can't be made as asked, each reason at the field it concerns. */
internal class InvalidPregnancyCorrection(
    errors: List<FieldError>,
) : InvalidInput("ORDERS_PREGNANCY_CORRECTION_INVALID", "What the visit says of a pregnancy can't be corrected as asked", errors)
