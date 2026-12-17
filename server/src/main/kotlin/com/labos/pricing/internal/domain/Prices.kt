package com.labos.pricing.internal.domain

import com.labos.catalog.OrderablePackage
import com.labos.catalog.OrderableTest
import com.labos.platform.FieldError
import com.labos.platform.IST
import com.labos.platform.Paise
import java.time.Instant
import java.time.LocalDate

/**
 * A price on a card, from the moment it takes effect (ADR-038), or, with no [amount], the test
 * coming off the card from then (ADR-051).
 */
internal data class Price(
    val amount: Paise?,
    val effectiveFrom: Instant,
)

/** A test on a card: its price in effect now, if it has one, and the next change scheduled, which may take it off. */
internal data class RateItem(
    val test: OrderableTest,
    val current: Price?,
    val next: Price?,
)

/** The limits of a price (REQ-PRIC-001): whole paise, from ₹0 to ₹10,00,000. */
internal object PriceRules {
    val MAX = Paise(100_000_000)

    fun check(amount: Paise) {
        if (amount < Paise.ZERO || amount > MAX) throw InvalidPrice(listOf(FieldError("amountPaise", "Range")))
    }

    /** When a change made at [now] takes effect: now, or the start of [effectiveOn] in IST, a later day up to a year ahead. */
    fun start(
        effectiveOn: LocalDate?,
        now: Instant,
    ): Instant {
        val today = now.atZone(IST).toLocalDate()
        return when {
            effectiveOn == null || effectiveOn == today -> now
            effectiveOn.isBefore(today) -> throw InvalidPrice(listOf(FieldError(EFFECTIVE_ON, "Past")))
            effectiveOn.isAfter(today.plusYears(1)) -> throw InvalidPrice(listOf(FieldError(EFFECTIVE_ON, "Range")))
            else -> effectiveOn.atStartOfDay(IST).toInstant()
        }
    }

    private const val EFFECTIVE_ON = "effectiveOn"
}

/** A package on a card: its price in effect now, if it has one, and the next change scheduled (ADR-052). */
internal data class PackageRateItem(
    val pkg: OrderablePackage,
    val current: Price?,
    val next: Price?,
)

/** Every test and package the lab can order, with its prices on one card. */
internal data class CardPrices(
    val items: List<RateItem>,
    val packages: List<PackageRateItem>,
)
