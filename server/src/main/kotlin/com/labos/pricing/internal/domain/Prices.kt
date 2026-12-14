package com.labos.pricing.internal.domain

import com.labos.catalog.OrderableTest
import com.labos.platform.FieldError
import com.labos.platform.Paise
import java.time.Instant

/** A walk-in price, from the moment it takes effect (ADR-038). */
internal data class Price(
    val amount: Paise,
    val effectiveFrom: Instant,
)

/** A test on the walk-in card: its price in effect now, if it has one, and the next change scheduled. */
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
}
