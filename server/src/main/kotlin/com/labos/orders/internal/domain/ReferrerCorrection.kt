package com.labos.orders.internal.domain

import com.labos.identity.ReferringPractitioner
import com.labos.orders.VisitId
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.UserId
import java.time.Instant
import java.util.UUID

/**
 * A correction of who referred a visit's patient (ADR-074): who the visit named before and names
 * now, each as they were then, or nobody when the patient came on their own; why; and by whom.
 */
internal data class ReferrerCorrection(
    val id: UUID,
    val visitId: VisitId,
    val previous: ReferringPractitioner?,
    val corrected: ReferringPractitioner?,
    val reason: String,
    val correctedBy: UserId,
    val correctedAt: Instant,
) {
    init {
        require(previous?.id != corrected?.id) { "A correction changes who the visit names" }
        require(reason.isNotBlank() && reason.length <= MAX_REASON) { "A correction has a reason" }
    }

    override fun toString(): String = "ReferrerCorrection($id)"

    companion object {
        const val MAX_REASON = 500
    }
}

/** A correction that can't be made as asked, each reason at the field it concerns. */
internal class InvalidReferrerCorrection(
    errors: List<FieldError>,
) : InvalidInput("ORDERS_REFERRER_CORRECTION_INVALID", "The referring doctor can't be corrected as asked", errors)
