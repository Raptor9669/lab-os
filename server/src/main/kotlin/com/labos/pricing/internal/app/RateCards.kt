package com.labos.pricing.internal.app

import com.labos.catalog.TestId
import com.labos.catalog.Tests
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.IST
import com.labos.platform.Paise
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.nowMicros
import com.labos.pricing.internal.PricingFeatures
import com.labos.pricing.internal.PricingPermissions
import com.labos.pricing.internal.db.RateCardRepository
import com.labos.pricing.internal.domain.InvalidPrice
import com.labos.pricing.internal.domain.Price
import com.labos.pricing.internal.domain.PriceRules
import com.labos.pricing.internal.domain.RateItem
import com.labos.pricing.internal.domain.TestNotOrderable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/**
 * The lab's walk-in rate card (REQ-PRIC-001, REQ-PRIC-003, ADR-038): every orderable test with its
 * price in effect and the next change scheduled, and the admin's price changes, each audited.
 */
@Service
internal class RateCards(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val tests: Tests,
    private val cards: RateCardRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Every test the lab can order, by code, at its walk-in rate. */
    @Transactional(readOnly = true)
    fun walkIn(): List<RateItem> {
        entitlements.require(PricingFeatures.RATES)
        policy.require(PricingPermissions.VIEW_RATES, Purpose.BILLING)
        val orderable = tests.orderable()
        val card = cards.walkInCard() ?: return orderable.map { RateItem(it, current = null, next = null) }
        val now = clock.nowMicros()
        val current = cards.currentPrices(card, now)
        val next = cards.nextPrices(card, now)
        return orderable.map { RateItem(it, current[it.id.value], next[it.id.value]) }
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
        val from = start(effectiveOn, now)
        val orderable = tests.orderable(listOf(test))[test] ?: throw TestNotOrderable()
        val by = ActorContext.current().userId?.value
        val card = cards.ensureWalkInCard(now, by)
        cards.insertPrice(card, test.value, Price(amount, from), now, by)
        auditLog.record(
            AuditEntry(
                "pricing.price.set",
                ENTITY,
                card,
                Purpose.BILLING,
                detail = mapOf("test" to orderable.code, "amountPaise" to amount.value, "effectiveFrom" to from.toString()),
            ),
        )
        val ids = listOf(test.value)
        return RateItem(orderable, cards.currentPrices(card, now, ids)[test.value], cards.nextPrices(card, now, ids)[test.value])
    }

    /** When a price set at [now] takes effect: now, or the start of a later day, up to a year ahead. */
    private fun start(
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

    private companion object {
        const val ENTITY = "pricing.rate-card"
        const val EFFECTIVE_ON = "effectiveOn"
    }
}
