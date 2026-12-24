package com.labos.orders.internal.app

import com.labos.orders.VisitRateCard
import com.labos.orders.internal.domain.RateCardReferences
import com.labos.platform.FieldError
import com.labos.pricing.Pricing
import com.labos.pricing.RateCardId
import org.springframework.stereotype.Component

/** The rate card the desk chooses for a visit, with the reference the card asks for (ADR-051). */
@Component
internal class VisitRateCards(
    private val pricing: Pricing,
) {
    /**
     * Rate card [id] as the visit keeps it, with the [reference] it asks for; null, with the reasons
     * in [errors], when the lab has no such active card. A missing or malformed reference is a reason too.
     */
    fun chosen(
        id: RateCardId,
        reference: String?,
        errors: MutableList<FieldError>,
    ): VisitRateCard? {
        val card = pricing.card(id)?.takeIf { it.active }
        if (card == null) {
            errors += FieldError(CARD, "Unavailable")
            return null
        }
        val typed = reference?.takeIf { it.isNotBlank() }
        val label = card.referenceLabel
        val problem =
            when {
                label == null -> if (typed == null) null else "NotAllowed"
                typed == null -> "Required"
                RateCardReferences.parse(typed) == null -> "Format"
                else -> null
            }
        if (problem != null) errors += FieldError(REFERENCE, problem)
        val kept = if (label == null || typed == null) null else RateCardReferences.parse(typed)
        return VisitRateCard(card.id, card.kind, card.name, label?.takeIf { kept != null }, kept)
    }

    companion object {
        /** The request's fields the card and its reference come in. */
        const val CARD = "rateCardId"
        const val REFERENCE = "rateCardReference"
    }
}
