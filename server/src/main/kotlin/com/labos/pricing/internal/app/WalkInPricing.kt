package com.labos.pricing.internal.app

import com.labos.catalog.TestId
import com.labos.catalog.Tests
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.nowMicros
import com.labos.platform.total
import com.labos.pricing.Pricing
import com.labos.pricing.Quote
import com.labos.pricing.QuoteLine
import com.labos.pricing.internal.PricingFeatures
import com.labos.pricing.internal.PricingPermissions
import com.labos.pricing.internal.db.RateCardRepository
import com.labos.pricing.internal.domain.InvalidQuote
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** Quotes at the walk-in rate, for other modules (pricing's public API, REQ-PRIC-002). */
@Service
internal class WalkInPricing(
    private val catalog: Tests,
    private val cards: RateCardRepository,
    private val clock: Clock,
) : Pricing {
    @Transactional(readOnly = true)
    override fun quote(tests: List<TestId>): Quote {
        if (tests.isEmpty() || tests.size > MAX_LINES) throw InvalidQuote(listOf(FieldError("testId", "Size")))
        val now = clock.nowMicros()
        val orderable = catalog.orderable(tests.toSet())
        val prices = cards.walkInCard()?.let { card -> cards.currentPrices(card, now, tests.map { it.value }) }.orEmpty()
        val seen = mutableSetOf<TestId>()
        val errors = mutableListOf<FieldError>()
        val lines =
            tests.mapIndexedNotNull { index, id ->
                val test = orderable[id]
                val price = prices[id.value]
                val problem =
                    when {
                        !seen.add(id) -> "Duplicate"
                        test == null -> "NotOrderable"
                        price == null -> "NotPriced"
                        else -> null
                    }
                problem?.let { errors += FieldError("testId[$index]", it) }
                if (test == null || price == null || problem != null) null else QuoteLine(test, price.amount)
            }
        if (errors.isNotEmpty()) throw InvalidQuote(errors)
        return Quote(lines, lines.map { it.amount }.total(), now)
    }

    private companion object {
        /** The most tests one visit orders (the contract's limit). */
        const val MAX_LINES = 50
    }
}

/** A quote for staff, who see the total before the desk creates the visit (ADR-038). */
@Service
internal class QuoteTests(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val pricing: Pricing,
) {
    @Transactional(readOnly = true)
    fun quote(tests: List<TestId>): Quote {
        entitlements.require(PricingFeatures.RATES)
        policy.require(PricingPermissions.QUOTE, Purpose.BILLING)
        return pricing.quote(tests)
    }
}
