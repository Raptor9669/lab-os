package com.labos.pricing.internal.app

import com.labos.catalog.TestId
import com.labos.catalog.Tests
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Paise
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.nowMicros
import com.labos.platform.total
import com.labos.pricing.Pricing
import com.labos.pricing.Quote
import com.labos.pricing.QuoteLine
import com.labos.pricing.QuoteProblem
import com.labos.pricing.QuoteResult
import com.labos.pricing.RateCardId
import com.labos.pricing.RateCardInfo
import com.labos.pricing.internal.PricingFeatures
import com.labos.pricing.internal.PricingPermissions
import com.labos.pricing.internal.db.RateCardRepository
import com.labos.pricing.internal.domain.InvalidQuote
import com.labos.pricing.internal.domain.RateCard
import com.labos.pricing.internal.domain.RateCardStatus
import com.labos.pricing.internal.domain.UnlistedTests
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** Quotes on the walk-in card or a named card, for other modules (pricing's public API, REQ-PRIC-002, REQ-PRIC-005). */
@Service
internal class RateCardPricing(
    private val catalog: Tests,
    private val cards: RateCardRepository,
    private val clock: Clock,
) : Pricing {
    @Transactional(readOnly = true)
    override fun quote(
        tests: List<TestId>,
        card: RateCardId?,
    ): QuoteResult {
        require(tests.size in 1..Pricing.MAX_TESTS) { "A quote prices 1 to ${Pricing.MAX_TESTS} tests" }
        val named = card?.let(cards::find)?.takeIf { it.status == RateCardStatus.ACTIVE }
        if (card != null && named == null) return QuoteResult.CardUnavailable
        val now = clock.nowMicros()
        val prices = PriceBook(named, tests.map { it.value }, now)
        val orderable = catalog.orderable(tests.toSet())
        val seen = mutableSetOf<TestId>()
        val problems = mutableMapOf<Int, QuoteProblem>()
        val lines =
            tests.mapIndexedNotNull { index, id ->
                val test = orderable[id]
                val price = prices.of(id.value)
                val problem =
                    when {
                        !seen.add(id) -> QuoteProblem.DUPLICATE
                        test == null -> QuoteProblem.NOT_ORDERABLE
                        price == null -> QuoteProblem.NOT_PRICED
                        else -> null
                    }
                problem?.let { problems[index] = it }
                if (problem == null && test != null && price != null) QuoteLine(test, price.first, atWalkInRate = price.second) else null
            }
        if (problems.isNotEmpty()) return QuoteResult.Refused(problems)
        return QuoteResult.Priced(Quote(lines, lines.map { it.amount }.total(), now, named?.info()))
    }

    @Transactional(readOnly = true)
    override fun card(id: RateCardId): RateCardInfo? = cards.find(id)?.info()

    /** The prices of a list's [tests] at [now]: on the [named] card, else at the walk-in rate where it has none and allows it. */
    private inner class PriceBook(
        private val named: RateCard?,
        tests: Collection<UUID>,
        now: Instant,
    ) {
        private val onCard = named?.let { cards.currentPrices(it.id.value, now, tests) }.orEmpty()
        private val walkIn =
            if (named == null || named.unlisted == UnlistedTests.WALK_IN) {
                cards.walkInCard()?.let { cards.currentPrices(it, now, tests) }.orEmpty()
            } else {
                emptyMap()
            }

        /** [test]'s amount, and whether it is at the walk-in rate in place of the card's; null when it has no price. */
        fun of(test: UUID): Pair<Paise, Boolean>? {
            if (named == null) return walkIn[test]?.amount?.let { it to false }
            return onCard[test]?.amount?.let { it to false } ?: walkIn[test]?.amount?.let { it to true }
        }
    }
}

/** A quote for staff, who see the total before the desk creates the visit (ADR-038, ADR-051). */
@Service
internal class QuoteTests(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val pricing: Pricing,
) {
    /** [tests] at the prices in effect now on [card], or at the walk-in rate. */
    @Transactional(readOnly = true)
    fun quote(
        tests: List<TestId>,
        card: RateCardId?,
    ): Quote {
        entitlements.require(PricingFeatures.RATES)
        policy.require(PricingPermissions.QUOTE, Purpose.BILLING)
        if (tests.isEmpty() || tests.size > Pricing.MAX_TESTS) throw InvalidQuote(listOf(FieldError(TESTS, "Size")))
        return when (val result = pricing.quote(tests, card)) {
            is QuoteResult.Priced -> {
                result.quote
            }

            is QuoteResult.Refused -> {
                throw InvalidQuote(result.problems.map { (index, problem) -> FieldError("$TESTS[$index]", problem.code) })
            }

            QuoteResult.CardUnavailable -> {
                throw InvalidQuote(listOf(FieldError(CARD, "Unavailable")))
            }
        }
    }

    private companion object {
        /** The query parameters the tests and the card come in. */
        const val TESTS = "testId"
        const val CARD = "rateCardId"
    }
}
