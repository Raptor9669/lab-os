package com.labos.pricing

import com.labos.catalog.OrderableTest
import com.labos.catalog.TestId
import com.labos.platform.Paise
import java.time.Instant

/** One test of a quote, at its walk-in price. */
data class QuoteLine(
    val test: OrderableTest,
    val amount: Paise,
)

/** What a list of tests costs at the walk-in rate at [pricedAt] (REQ-PRIC-002). */
data class Quote(
    val lines: List<QuoteLine>,
    val total: Paise,
    val pricedAt: Instant,
)

/** Why a test on a list can't be quoted. */
enum class QuoteProblem(
    /** The code a problem's field error gives for it. */
    val code: String,
) {
    /** The lab has no such test with an active version. */
    NOT_ORDERABLE("NotOrderable"),

    /** The test has no walk-in price in effect. */
    NOT_PRICED("NotPriced"),

    /** The test is on the list already. */
    DUPLICATE("Duplicate"),
}

/** A quote, or why some tests on the list can't be quoted, by their place in it. */
sealed interface QuoteResult {
    data class Priced(
        val quote: Quote,
    ) : QuoteResult

    data class Refused(
        val problems: Map<Int, QuoteProblem>,
    ) : QuoteResult
}

/**
 * Prices tests for the modules that order and bill them (ADR-038). It checks no permission: the use
 * case calling it has checked its own, and refuses the list in its own words.
 */
interface Pricing {
    /** [tests], from 1 to [MAX_TESTS] of them, at the walk-in prices in effect now, a line for each in the same order. */
    fun quote(tests: List<TestId>): QuoteResult

    companion object {
        /** The most tests one quote, or one visit, prices. */
        const val MAX_TESTS = 50
    }
}
