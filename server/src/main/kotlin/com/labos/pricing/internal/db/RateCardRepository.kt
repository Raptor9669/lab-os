package com.labos.pricing.internal.db

import com.labos.platform.Ids
import com.labos.platform.Paise
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import com.labos.pricing.internal.db.jooq.Tables.RATE_CARD
import com.labos.pricing.internal.db.jooq.Tables.RATE_CARD_ITEM
import com.labos.pricing.internal.domain.Price
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's walk-in rate card and its prices, which are only ever added (ADR-038). */
@Repository
internal class RateCardRepository(
    private val dsl: DSLContext,
) {
    /** The lab's walk-in card, if it has one yet. */
    fun walkInCard(): UUID? = dsl.select(RATE_CARD.ID).from(RATE_CARD).where(RATE_CARD.KIND.eq(WALK_IN)).fetchOne(RATE_CARD.ID)

    /** The lab's walk-in card, added if it has none yet: whoever adds it first, the lab has one. */
    fun ensureWalkInCard(
        at: Instant,
        by: UUID?,
    ): UUID {
        dsl
            .insertInto(RATE_CARD)
            .set(RATE_CARD.ID, Ids.new())
            .set(RATE_CARD.TENANT_ID, TenantContext.current().value)
            .set(RATE_CARD.KIND, WALK_IN)
            .set(RATE_CARD.CREATED_AT, at.atUtc())
            .set(RATE_CARD.CREATED_BY, by)
            .onConflictDoNothing()
            .execute()
        return checkNotNull(walkInCard()) { "The walk-in card was just added" }
    }

    fun insertPrice(
        card: UUID,
        test: UUID,
        price: Price,
        setAt: Instant,
        by: UUID?,
    ) {
        dsl
            .insertInto(RATE_CARD_ITEM)
            .set(RATE_CARD_ITEM.ID, Ids.new())
            .set(RATE_CARD_ITEM.TENANT_ID, TenantContext.current().value)
            .set(RATE_CARD_ITEM.RATE_CARD_ID, card)
            .set(RATE_CARD_ITEM.TEST_ID, test)
            .set(RATE_CARD_ITEM.AMOUNT_PAISE, price.amount.value)
            .set(RATE_CARD_ITEM.EFFECTIVE_FROM, price.effectiveFrom.atUtc())
            .set(RATE_CARD_ITEM.SET_AT, setAt.atUtc())
            .set(RATE_CARD_ITEM.SET_BY, by)
            .execute()
    }

    /**
     * The price in effect at [at] of each test on [card], or of [tests] only: the latest to have
     * started, and of two that started together, the one set later.
     */
    fun currentPrices(
        card: UUID,
        at: Instant,
        tests: Collection<UUID>? = null,
    ): Map<UUID, Price> =
        prices(
            RATE_CARD_ITEM.EFFECTIVE_FROM.le(at.atUtc()),
            card,
            tests,
            RATE_CARD_ITEM.EFFECTIVE_FROM.desc(),
        )

    /** The next change scheduled after [at] for each test on [card], or for [tests] only. */
    fun nextPrices(
        card: UUID,
        at: Instant,
        tests: Collection<UUID>? = null,
    ): Map<UUID, Price> =
        prices(
            RATE_CARD_ITEM.EFFECTIVE_FROM.gt(at.atUtc()),
            card,
            tests,
            RATE_CARD_ITEM.EFFECTIVE_FROM.asc(),
        )

    private fun prices(
        starting: Condition,
        card: UUID,
        tests: Collection<UUID>?,
        order: org.jooq.SortField<*>,
    ): Map<UUID, Price> =
        dsl
            .select(RATE_CARD_ITEM.TEST_ID, RATE_CARD_ITEM.AMOUNT_PAISE, RATE_CARD_ITEM.EFFECTIVE_FROM)
            .distinctOn(RATE_CARD_ITEM.TEST_ID)
            .from(RATE_CARD_ITEM)
            .where(RATE_CARD_ITEM.RATE_CARD_ID.eq(card), starting)
            .and(if (tests == null) DSL.noCondition() else RATE_CARD_ITEM.TEST_ID.`in`(tests))
            .orderBy(RATE_CARD_ITEM.TEST_ID, order, RATE_CARD_ITEM.SET_AT.desc())
            .fetch()
            .associate { (test, amount, from) -> test to Price(Paise(amount), from.toInstant()) }

    private companion object {
        const val WALK_IN = "walk_in"
    }
}
