package com.labos.pricing.internal.app

import com.labos.catalog.TestId
import com.labos.catalog.Tests
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Paise
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.nowMicros
import com.labos.pricing.internal.PricingFeatures
import com.labos.pricing.internal.PricingPermissions
import com.labos.pricing.internal.db.RateCardRepository
import com.labos.pricing.internal.domain.Price
import com.labos.pricing.internal.domain.PriceRules
import com.labos.pricing.internal.domain.RateItem
import com.labos.pricing.internal.domain.TestNotOrderable
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * The lab's walk-in rate card (REQ-PRIC-001, REQ-PRIC-003, ADR-038): every orderable test with its
 * price in effect and the next change scheduled, and the admin's price changes, each audited.
 */
@Service
internal class RateCards(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val cards: RateCardRepository,
    private val items: CardItems,
    private val clock: Clock,
) {
    /** Every test the lab can order, by code, at its walk-in rate. */
    @Transactional(readOnly = true)
    fun walkIn(): List<RateItem> {
        entitlements.require(PricingFeatures.RATES)
        policy.require(PricingPermissions.VIEW_RATES, Purpose.BILLING)
        return items.of(cards.walkInCard(), clock.nowMicros())
    }

    /** Sets [test]'s walk-in price to [amount] from now or, given a later day, from its start in IST. */
    @Transactional
    fun setPrice(
        test: TestId,
        amount: Paise,
        effectiveOn: LocalDate?,
    ): RateItem {
        entitlements.require(PricingFeatures.RATES)
        policy.require(PricingPermissions.MANAGE_RATES, Purpose.BILLING)
        PriceRules.check(amount)
        val now = clock.nowMicros()
        val card = cards.ensureWalkInCard(now, ActorContext.current().userId?.value)
        return items.change(card, test, Price(amount, PriceRules.start(effectiveOn, now)), now)
    }
}

/** The tests on a card and the changes to their prices, for both kinds of card. */
@Component
internal class CardItems(
    private val tests: Tests,
    private val cards: RateCardRepository,
    private val auditLog: AuditLog,
) {
    /** Every test the lab can order, by code, with its price on [card] at [now]; none priced when there is no card yet. */
    fun of(
        card: UUID?,
        now: Instant,
    ): List<RateItem> {
        val orderable = tests.orderable()
        if (card == null) return orderable.map { RateItem(it, current = null, next = null) }
        val current = cards.currentPrices(card, now)
        val next = cards.nextPrices(card, now)
        return orderable.map { RateItem(it, current[it.id.value], next[it.id.value]) }
    }

    /** Adds [price] for [test] to [card], audited, and returns the test's prices on it after. */
    fun change(
        card: UUID,
        test: TestId,
        price: Price,
        now: Instant,
    ): RateItem {
        val orderable = tests.orderable(listOf(test))[test] ?: throw TestNotOrderable()
        cards.insertPrice(card, test.value, price, now, ActorContext.current().userId?.value)
        val amount = price.amount
        auditLog.record(
            AuditEntry(
                if (amount == null) "pricing.price.withdrawn" else "pricing.price.set",
                ENTITY,
                card,
                Purpose.BILLING,
                detail =
                    buildMap {
                        put("test", orderable.code)
                        if (amount != null) put("amountPaise", amount.value)
                        put("effectiveFrom", price.effectiveFrom.toString())
                    },
            ),
        )
        val ids = listOf(test.value)
        return RateItem(orderable, cards.currentPrices(card, now, ids)[test.value], cards.nextPrices(card, now, ids)[test.value])
    }

    companion object {
        const val ENTITY = "pricing.rate-card"
    }
}
