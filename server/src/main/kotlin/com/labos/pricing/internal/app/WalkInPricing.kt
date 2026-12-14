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
import com.labos.pricing.QuoteProblem
import com.labos.pricing.QuoteResult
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
    override fun quote(tests: List<TestId>): QuoteResult {
        require(tests.size in 1..Pricing.MAX_TESTS) { "A quote prices 1 to ${Pricing.MAX_TESTS} tests" }
        val now = clock.nowMicros()
        val orderable = catalog.orderable(tests.toSet())
        val prices = cards.walkInCard()?.let { card -> cards.currentPrices(card, now, tests.map { it.value }) }.orEmpty()
        val seen = mutableSetOf<TestId>()
        val problems = mutableMapOf<Int, QuoteProblem>()
        val lines =
            tests.mapIndexedNotNull { index, id ->
                val test = orderable[id]
                val price = prices[id.value]
                val problem =
                    when {
                        !seen.add(id) -> QuoteProblem.DUPLICATE
                        test == null -> QuoteProblem.NOT_ORDERABLE
                        price == null -> QuoteProblem.NOT_PRICED
                        else -> null
                    }
                problem?.let { problems[index] = it }
                if (problem == null && test != null && price != null) QuoteLine(test, price.amount) else null
            }
        return if (problems.isEmpty()) {
            QuoteResult.Priced(
                Quote(
                    lines,
                    lines.map {
                        it.amount
                    }.total(),
                    now,
                ),
            )
        } else {
            QuoteResult.Refused(problems)
        }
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
        if (tests.isEmpty() || tests.size > Pricing.MAX_TESTS) throw InvalidQuote(listOf(FieldError(FIELD, "Size")))
        return when (val result = pricing.quote(tests)) {
            is QuoteResult.Priced -> result.quote

            is QuoteResult.Refused -> throw InvalidQuote(
                result.problems.map { (index, problem) ->
                    FieldError("$FIELD[$index]", problem.code)
                },
            )
        }
    }

    private companion object {
        /** The query parameter the tests come in. */
        const val FIELD = "testId"
    }
}
