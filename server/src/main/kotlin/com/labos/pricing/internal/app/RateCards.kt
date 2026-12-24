package com.labos.pricing.internal.app

import com.labos.catalog.PackageId
import com.labos.catalog.Packages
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
import com.labos.pricing.internal.db.Priced
import com.labos.pricing.internal.db.RateCardRepository
import com.labos.pricing.internal.domain.CardPrices
import com.labos.pricing.internal.domain.PackageNotOrderable
import com.labos.pricing.internal.domain.PackageRateItem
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
 * The lab's walk-in rate card (REQ-PRIC-001, REQ-PRIC-003, REQ-PRIC-006, ADR-038, ADR-052): every
 * orderable test and package with its price in effect and the next change scheduled, and the
 * admin's price changes, each audited.
 */
@Service
internal class RateCards(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val cards: RateCardRepository,
    private val items: CardItems,
    private val clock: Clock,
) {
    /** Every test and package the lab can order, by code, at its walk-in rate. */
    @Transactional(readOnly = true)
    fun walkIn(): CardPrices {
        entitlements.requireReadable(PricingFeatures.RATES)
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
        val (card, price, now) = priceToSet(amount, effectiveOn)
        return items.change(card, test, price, now)
    }

    /** Sets [pkg]'s walk-in price to [amount] from now or, given a later day, from its start in IST. */
    @Transactional
    fun setPackagePrice(
        pkg: PackageId,
        amount: Paise,
        effectiveOn: LocalDate?,
    ): PackageRateItem {
        val (card, price, now) = priceToSet(amount, effectiveOn)
        return items.change(card, pkg, price, now)
    }

    private fun priceToSet(
        amount: Paise,
        effectiveOn: LocalDate?,
    ): Triple<UUID, Price, Instant> {
        entitlements.require(PricingFeatures.RATES)
        policy.require(PricingPermissions.MANAGE_RATES, Purpose.BILLING)
        PriceRules.check(amount)
        val now = clock.nowMicros()
        val card = cards.ensureWalkInCard(now, ActorContext.current().userId?.value)
        return Triple(card, Price(amount, PriceRules.start(effectiveOn, now)), now)
    }
}

/** The tests and packages on a card and the changes to their prices, for both kinds of card. */
@Component
internal class CardItems(
    private val tests: Tests,
    private val packages: Packages,
    private val cards: RateCardRepository,
    private val auditLog: AuditLog,
) {
    /** Every test and package the lab can order, by code, with its price on [card] at [now]; none priced when there is no card yet. */
    fun of(
        card: UUID?,
        now: Instant,
    ): CardPrices {
        val orderable = tests.orderable()
        val orderablePackages = packages.orderable()
        if (card == null) {
            return CardPrices(orderable.map { RateItem(it, null, null) }, orderablePackages.map { PackageRateItem(it, null, null) })
        }
        val current = cards.currentPrices(Priced.TEST, card, now)
        val next = cards.nextPrices(Priced.TEST, card, now)
        val currentPackages = cards.currentPrices(Priced.PACKAGE, card, now)
        val nextPackages = cards.nextPrices(Priced.PACKAGE, card, now)
        return CardPrices(
            orderable.map { RateItem(it, current[it.id.value], next[it.id.value]) },
            orderablePackages.map { PackageRateItem(it, currentPackages[it.id.value], nextPackages[it.id.value]) },
        )
    }

    /** Adds [price] for [test] to [card], audited, and returns the test's prices on it after. */
    fun change(
        card: UUID,
        test: TestId,
        price: Price,
        now: Instant,
    ): RateItem {
        val orderable = tests.orderable(listOf(test))[test] ?: throw TestNotOrderable()
        val (current, next) = changed(Priced.TEST, card, test.value, "test" to orderable.code, price, now)
        return RateItem(orderable, current, next)
    }

    /** Adds [price] for [pkg] to [card], audited, and returns the package's prices on it after. */
    fun change(
        card: UUID,
        pkg: PackageId,
        price: Price,
        now: Instant,
    ): PackageRateItem {
        val orderable = packages.orderable(listOf(pkg))[pkg] ?: throw PackageNotOrderable()
        val (current, next) = changed(Priced.PACKAGE, card, pkg.value, "package" to orderable.code, price, now)
        return PackageRateItem(orderable, current, next)
    }

    /** Adds [price] for [item] to [card], audited as [named], and returns its prices in effect and next. */
    private fun changed(
        of: Priced,
        card: UUID,
        item: UUID,
        named: Pair<String, String>,
        price: Price,
        now: Instant,
    ): Pair<Price?, Price?> {
        cards.insertPrice(of, card, item, price, now, ActorContext.current().userId?.value)
        val amount = price.amount
        auditLog.record(
            AuditEntry(
                if (amount == null) "pricing.price.withdrawn" else "pricing.price.set",
                ENTITY,
                card,
                Purpose.BILLING,
                detail =
                    buildMap {
                        put(named.first, named.second)
                        if (amount != null) put("amountPaise", amount.value)
                        put("effectiveFrom", price.effectiveFrom.toString())
                    },
            ),
        )
        val ids = listOf(item)
        return cards.currentPrices(of, card, now, ids)[item] to cards.nextPrices(of, card, now, ids)[item]
    }

    companion object {
        const val ENTITY = "pricing.rate-card"
    }
}
