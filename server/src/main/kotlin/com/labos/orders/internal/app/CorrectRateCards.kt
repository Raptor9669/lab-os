package com.labos.orders.internal.app

import com.labos.orders.VisitId
import com.labos.orders.VisitRateCard
import com.labos.orders.VisitRepriceCheck
import com.labos.orders.Visits
import com.labos.orders.internal.OrdersFeatures
import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.db.RateCardCorrectionRepository
import com.labos.orders.internal.db.VisitRepository
import com.labos.orders.internal.domain.CorrectedPrices
import com.labos.orders.internal.domain.InvalidRateCardCorrection
import com.labos.orders.internal.domain.NamedCard
import com.labos.orders.internal.domain.RateCardCorrection
import com.labos.orders.internal.domain.Visit
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Paise
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import com.labos.pricing.Pricing
import com.labos.pricing.QuoteResult
import com.labos.pricing.RateCardId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Corrects the rate card a visit was priced on, before it is billed (REQ-ORDR-026, ADR-153): its tests and
 * packages still to be done take the prices in effect now on the right card, or at the walk-in rate,
 * with a reason. Its tests and their results stay as they are. The same card may be chosen again, to
 * take a price put right since.
 */
@Service
internal class CorrectRateCards(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val visits: VisitRepository,
    private val directory: Visits,
    private val corrections: RateCardCorrectionRepository,
    private val cards: VisitRateCards,
    private val pricing: Pricing,
    private val checks: List<VisitRepriceCheck>,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Prices [id] on [card] with the [reference] it asks for, or at the walk-in rate when [card] is null, for [reason]. */
    @Transactional
    fun correct(
        id: VisitId,
        card: RateCardId?,
        reference: String?,
        reason: String,
    ) {
        entitlements.require(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.CORRECT_VISITS, Purpose.CARE)
        val found =
            directory.find(id)?.takeIf { policy.allows(OrdersPermissions.CORRECT_VISITS, it.siteId) } ?: throw ResourceNotFound("visit")
        val errors = mutableListOf<FieldError>()
        val cleaned = reason.trim()
        when {
            cleaned.isEmpty() -> errors += FieldError(REASON, "Required")
            cleaned.length > RateCardCorrection.MAX_REASON -> errors += FieldError(REASON, "Size")
        }
        val chosen = card?.let { cards.chosen(it, reference, errors) }
        if (card == null && !reference.isNullOrBlank()) errors += FieldError(VisitRateCards.REFERENCE, "NotAllowed")
        if (errors.isNotEmpty()) throw InvalidRateCardCorrection(errors)
        // The bill's lock comes before the visit's, as when a bill changes its visit.
        checks.forEach { it.check(found) }
        val visit = checkNotNull(visits.lock(id, items = true)) { "The visit was just read" }
        val prices = prices(visit, card)
        val corrected = visit.at(chosen, prices)
        if (corrected == visit) throw InvalidRateCardCorrection(listOf(FieldError(VisitRateCards.CARD, "Unchanged")))

        val correction =
            RateCardCorrection(
                id = Ids.new(),
                visitId = id,
                previous = visit.rateCard?.let { NamedCard(it.id, it.name) },
                previousReference = visit.rateCard?.reference,
                previousTotal = visit.total,
                corrected = chosen?.let { NamedCard(it.id, it.name) },
                total = corrected.total,
                reason = cleaned,
                correctedBy = checkNotNull(ActorContext.current().userId) { "Staff correct visits" },
                correctedAt = clock.nowMicros(),
            )
        // Recorded first: the database takes a changed price only with its correction.
        corrections.insert(correction)
        visits.reprice(id, chosen, prices)
        recorded(correction)
    }

    /** What each live test and package of [visit] costs on [card]; each is asked for alone, so none is refused for another. */
    private fun prices(
        visit: Visit,
        card: RateCardId?,
    ): CorrectedPrices {
        val errors = mutableListOf<FieldError>()
        val items =
            visit.liveItems.filter { it.amount != null }.mapNotNull { item ->
                priced(pricing.quote(listOf(item.testId), card), "tests[${item.line}]", errors)?.let { item.line to it }
            }
        val packages =
            visit.livePackages.mapNotNull { pkg ->
                priced(pricing.quote(emptyList(), card, listOf(pkg.packageId)), "packages[${pkg.line}]", errors)?.let { pkg.line to it }
            }
        if (errors.isNotEmpty()) throw InvalidRateCardCorrection(errors)
        return CorrectedPrices(items.toMap(), packages.toMap())
    }

    /** The price [result] gives for the one thing asked about; null, with the reason at [field] in [errors], when it has none. */
    private fun priced(
        result: QuoteResult,
        field: String,
        errors: MutableList<FieldError>,
    ): Paise? {
        when (result) {
            is QuoteResult.Priced -> return result.quote.total
            is QuoteResult.Refused -> errors += FieldError(field, (result.problems.values + result.packageProblems.values).first().code)
            QuoteResult.CardUnavailable -> errors += FieldError(VisitRateCards.CARD, "Unavailable")
            QuoteResult.TooManyTests -> errors += FieldError(field, "Size")
        }
        return null
    }

    private fun Visit.at(
        card: VisitRateCard?,
        prices: CorrectedPrices,
    ): Visit =
        copy(
            rateCard = card,
            items = items.map { item -> prices.items[item.line]?.let { item.copy(amount = it) } ?: item },
            packages = packages.map { pkg -> prices.packages[pkg.line]?.let { pkg.copy(amount = it) } ?: pkg },
        )

    private fun recorded(correction: RateCardCorrection) {
        auditLog.record(
            AuditEntry(
                "orders.visit.rate-card-corrected",
                "orders.visit",
                correction.visitId.value,
                Purpose.BILLING,
                // The reason stays with the correction: the trail holds IDs and amounts.
                mapOf(
                    "correction" to correction.id,
                    "from" to (correction.previous?.id?.value?.toString() ?: WALK_IN),
                    "to" to (correction.corrected?.id?.value?.toString() ?: WALK_IN),
                    "fromTotalPaise" to correction.previousTotal.value,
                    "toTotalPaise" to correction.total.value,
                ),
            ),
        )
    }

    private companion object {
        const val REASON = "reason"
        const val WALK_IN = "walk-in"
    }
}
