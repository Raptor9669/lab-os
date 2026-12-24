package com.labos.orders.internal.domain

import com.labos.orders.VisitId
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.Paise
import com.labos.platform.UserId
import com.labos.pricing.RateCardId
import java.time.Instant
import java.util.UUID

/** A rate card as a correction names it. */
internal data class NamedCard(
    val id: RateCardId,
    val name: String,
)

/**
 * A correction of the rate card a visit was priced on (ADR-153): the card and the total before and
 * after, a null card being the walk-in rate; why; and by whom.
 */
internal data class RateCardCorrection(
    val id: UUID,
    val visitId: VisitId,
    val previous: NamedCard?,
    val previousReference: String?,
    val previousTotal: Paise,
    val corrected: NamedCard?,
    val total: Paise,
    val reason: String,
    val correctedBy: UserId,
    val correctedAt: Instant,
) {
    init {
        require(reason.isNotBlank() && reason.length <= MAX_REASON) { "A correction has a reason" }
    }

    override fun toString(): String = "RateCardCorrection($id)"

    companion object {
        const val MAX_REASON = 500
    }
}

/** What a visit's tests and packages cost once priced again, by line. */
internal data class CorrectedPrices(
    val items: Map<Int, Paise>,
    val packages: Map<Int, Paise>,
)

/** A correction that can't be made as asked, each reason at the field it concerns. */
internal class InvalidRateCardCorrection(
    errors: List<FieldError>,
) : InvalidInput("ORDERS_RATE_CARD_CORRECTION_INVALID", "The rate card can't be corrected as asked", errors)
