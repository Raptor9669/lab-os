package com.labos.pricing.internal.app

import com.labos.catalog.OrderablePackage
import com.labos.catalog.PackageId
import com.labos.catalog.Packages
import com.labos.catalog.TestId
import com.labos.catalog.Tests
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Paise
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.nowMicros
import com.labos.platform.total
import com.labos.pricing.PackageQuoteLine
import com.labos.pricing.Pricing
import com.labos.pricing.Quote
import com.labos.pricing.QuoteLine
import com.labos.pricing.QuoteProblem
import com.labos.pricing.QuoteResult
import com.labos.pricing.RateCardId
import com.labos.pricing.RateCardInfo
import com.labos.pricing.internal.PricingFeatures
import com.labos.pricing.internal.PricingPermissions
import com.labos.pricing.internal.db.Priced
import com.labos.pricing.internal.db.RateCardRepository
import com.labos.pricing.internal.domain.InvalidQuote
import com.labos.pricing.internal.domain.Price
import com.labos.pricing.internal.domain.RateCard
import com.labos.pricing.internal.domain.RateCardStatus
import com.labos.pricing.internal.domain.UnlistedTests
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * Quotes on the walk-in card or a named card, for other modules (pricing's public API,
 * REQ-PRIC-002, REQ-PRIC-005, REQ-PRIC-006).
 */
@Service
internal class RateCardPricing(
    private val catalog: Tests,
    private val packages: Packages,
    private val cards: RateCardRepository,
    private val clock: Clock,
) : Pricing {
    @Transactional(readOnly = true)
    override fun quote(
        tests: List<TestId>,
        card: RateCardId?,
        packages: List<PackageId>,
    ): QuoteResult {
        require(tests.size + packages.size > 0) { "A quote prices a test or a package" }
        require(tests.size <= Pricing.MAX_TESTS && packages.size <= Pricing.MAX_TESTS) {
            "A quote prices up to ${Pricing.MAX_TESTS} of each"
        }
        val named = card?.let(cards::find)?.takeIf { it.status == RateCardStatus.ACTIVE }
        if (card != null && named == null) return QuoteResult.CardUnavailable
        return priceOn(named, tests, packages)
    }

    @Transactional(readOnly = true)
    override fun card(id: RateCardId): RateCardInfo? = cards.find(id)?.info()

    @Transactional(readOnly = true)
    override fun cards(): List<RateCardInfo> = cards.findAll(status = null).map { it.info() }

    /** Prices [tests] and [packages] on [named], or the walk-in card when it is null. */
    private fun priceOn(
        named: RateCard?,
        tests: List<TestId>,
        packages: List<PackageId>,
    ): QuoteResult {
        val now = clock.nowMicros()
        val orderablePackages = this.packages.orderable(packages.toSet())
        val inPackages = packages.mapNotNull { orderablePackages[it] }.flatMap { it.tests }.distinctBy { it.id }
        if (tests.size + inPackages.size > Pricing.MAX_TESTS) return QuoteResult.TooManyTests
        val book = PriceBook(named, now, tests.map { it.value }, packages.map { it.value })
        val packed = mutableSetOf<TestId>()
        val (packageLines, packageProblems) = packageLines(packages, orderablePackages, book, packed)
        val (lines, problems) = testLines(tests, book, packed)
        if (problems.isNotEmpty() || packageProblems.isNotEmpty()) return QuoteResult.Refused(problems, packageProblems)
        val total = (lines.map { it.amount } + packageLines.map { it.amount }).total()
        return QuoteResult.Priced(Quote(lines, total, now, named?.info(), packageLines))
    }

    /**
     * A line for each of [tests], or why it has none: it can't be ordered, is listed twice, is in a
     * package on the list, or has no price.
     */
    private fun testLines(
        tests: List<TestId>,
        book: PriceBook,
        packed: Set<TestId>,
    ): Pair<List<QuoteLine>, Map<Int, QuoteProblem>> {
        val orderable = catalog.orderable(tests.toSet())
        val seen = mutableSetOf<TestId>()
        val problems = mutableMapOf<Int, QuoteProblem>()
        val lines =
            tests.mapIndexedNotNull { index, id ->
                val test = orderable[id]
                val price = book.of(Priced.TEST, id.value)
                val problem =
                    when {
                        !seen.add(id) || id in packed -> QuoteProblem.DUPLICATE
                        test == null -> QuoteProblem.NOT_ORDERABLE
                        price == null -> QuoteProblem.NOT_PRICED
                        else -> null
                    }
                problem?.let { problems[index] = it }
                if (problem == null && test != null && price != null) QuoteLine(test, price.first, atWalkInRate = price.second) else null
            }
        return lines to problems
    }

    /**
     * A line for each of [ids], or why it has none: it can't be ordered, has no test an earlier package
     * hasn't, or has no price. Each package's tests go into [packed]; one an earlier package has is done
     * once, there, though both are charged in full (ADR-148).
     */
    private fun packageLines(
        ids: List<PackageId>,
        orderable: Map<PackageId, OrderablePackage>,
        book: PriceBook,
        packed: MutableSet<TestId>,
    ): Pair<List<PackageQuoteLine>, Map<Int, QuoteProblem>> {
        val problems = mutableMapOf<Int, QuoteProblem>()
        val lines =
            ids.mapIndexedNotNull { index, id ->
                val pkg = orderable[id]
                val price = book.of(Priced.PACKAGE, id.value)
                val added = pkg?.tests.orEmpty().filter { it.id !in packed }
                val problem =
                    when {
                        pkg == null -> QuoteProblem.NOT_ORDERABLE
                        added.isEmpty() -> QuoteProblem.DUPLICATE
                        price == null -> QuoteProblem.NOT_PRICED
                        else -> null
                    }
                packed += added.map { it.id }
                problem?.let { problems[index] = it }
                if (problem == null && pkg != null &&
                    price != null
                ) {
                    PackageQuoteLine(pkg.copy(tests = added), price.first, atWalkInRate = price.second)
                } else {
                    null
                }
            }
        return lines to problems
    }

    /**
     * The prices of a list's [tests] and [packages] at [now]: on the [named] card, else at the
     * walk-in rate where it has none and allows it.
     */
    private inner class PriceBook(
        private val named: RateCard?,
        now: Instant,
        tests: Collection<UUID>,
        packages: Collection<UUID>,
    ) {
        private val onCard = named?.let { prices(it.id.value, now, tests, packages) }.orEmpty()
        private val walkIn =
            if (named == null || named.unlisted == UnlistedTests.WALK_IN) {
                cards.walkInCard()?.let { prices(it, now, tests, packages) }.orEmpty()
            } else {
                emptyMap()
            }

        /** [item]'s amount, and whether it is at the walk-in rate in place of the card's; null when it has no price. */
        fun of(
            priced: Priced,
            item: UUID,
        ): Pair<Paise, Boolean>? {
            val walkInAmount = walkIn[priced]?.get(item)?.amount
            if (named == null) return walkInAmount?.let { it to false }
            return onCard[priced]?.get(item)?.amount?.let { it to false } ?: walkInAmount?.let { it to true }
        }

        private fun prices(
            card: UUID,
            now: Instant,
            tests: Collection<UUID>,
            packages: Collection<UUID>,
        ): Map<Priced, Map<UUID, Price>> =
            mapOf(
                Priced.TEST to if (tests.isEmpty()) emptyMap() else cards.currentPrices(Priced.TEST, card, now, tests),
                Priced.PACKAGE to if (packages.isEmpty()) emptyMap() else cards.currentPrices(Priced.PACKAGE, card, now, packages),
            )
    }
}

/** A quote for staff, who see the total before the desk creates the visit (ADR-038, ADR-051, ADR-052). */
@Service
internal class QuoteTests(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val pricing: Pricing,
) {
    /** [tests] and [packages] at the prices in effect now on [card], or at the walk-in rate. */
    @Transactional(readOnly = true)
    fun quote(
        tests: List<TestId>,
        packages: List<PackageId>,
        card: RateCardId?,
    ): Quote {
        entitlements.require(PricingFeatures.RATES)
        policy.require(PricingPermissions.QUOTE, Purpose.BILLING)
        val size = tests.size + packages.size
        if (size == 0 || tests.size > Pricing.MAX_TESTS || packages.size > Pricing.MAX_TESTS) throw tooMany()
        return when (val result = pricing.quote(tests, card, packages)) {
            is QuoteResult.Priced -> {
                result.quote
            }

            is QuoteResult.Refused -> {
                throw InvalidQuote(
                    result.problems.map { (index, problem) -> FieldError("$TESTS[$index]", problem.code) } +
                        result.packageProblems.map { (index, problem) -> FieldError("$PACKAGES[$index]", problem.code) },
                )
            }

            QuoteResult.TooManyTests -> {
                throw tooMany()
            }

            QuoteResult.CardUnavailable -> {
                throw InvalidQuote(listOf(FieldError(CARD, "Unavailable")))
            }
        }
    }

    private fun tooMany() = InvalidQuote(listOf(FieldError(TESTS, "Size")))

    private companion object {
        /** The query parameters the tests, the packages and the card come in. */
        const val TESTS = "testId"
        const val PACKAGES = "packageId"
        const val CARD = "rateCardId"
    }
}
