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

/**
 * Prices tests for the modules that order and bill them (ADR-038). It checks no permission: the use
 * case calling it has checked its own.
 */
interface Pricing {
    /**
     * [tests] at the walk-in prices in effect now, a line for each in the same order. Refuses, with
     * `PRICING_QUOTE_INVALID`, a test that can't be ordered, has no price, or is listed twice.
     */
    fun quote(tests: List<TestId>): Quote
}
