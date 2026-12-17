package com.labos.pricing.internal.db

import com.labos.platform.Ids
import com.labos.platform.Paise
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import com.labos.pricing.RateCardId
import com.labos.pricing.RateCardKind
import com.labos.pricing.internal.db.jooq.Tables.RATE_CARD
import com.labos.pricing.internal.db.jooq.Tables.RATE_CARD_ITEM
import com.labos.pricing.internal.db.jooq.tables.records.RateCardRecord
import com.labos.pricing.internal.domain.Price
import com.labos.pricing.internal.domain.RateCard
import com.labos.pricing.internal.domain.RateCardStatus
import com.labos.pricing.internal.domain.UnlistedTests
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.SortField
import org.jooq.impl.DSL
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's rate cards and their prices, which are only ever added (ADR-038, ADR-051). */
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

    /** The lab's card [id], other than the walk-in card. */
    fun find(id: RateCardId): RateCard? =
        dsl
            .selectFrom(RATE_CARD)
            .where(RATE_CARD.ID.eq(id.value), RATE_CARD.KIND.ne(WALK_IN))
            .fetchOne()
            ?.let(::toCard)

    /** The lab's cards other than the walk-in card, by name, those with [status] only when given. */
    fun findAll(status: RateCardStatus?): List<RateCard> =
        dsl
            .selectFrom(RATE_CARD)
            .where(RATE_CARD.KIND.ne(WALK_IN))
            .and(if (status == null) DSL.noCondition() else RATE_CARD.STATUS.eq(status.code))
            .orderBy(DSL.lower(RATE_CARD.NAME), RATE_CARD.ID)
            .fetch()
            .map(::toCard)

    /** Whether another of the lab's cards than [except] has [name], whatever its case. */
    fun nameTaken(
        name: String,
        except: RateCardId? = null,
    ): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from(RATE_CARD)
                .where(DSL.lower(RATE_CARD.NAME).eq(name.lowercase()))
                .and(if (except == null) DSL.noCondition() else RATE_CARD.ID.ne(except.value)),
        )

    /** Adds [card]; false when another card took its name first. */
    fun insert(
        card: RateCard,
        by: UUID?,
    ): Boolean =
        dsl
            .insertInto(RATE_CARD)
            .set(RATE_CARD.ID, card.id.value)
            .set(RATE_CARD.TENANT_ID, TenantContext.current().value)
            .set(RATE_CARD.KIND, card.kind.code)
            .set(RATE_CARD.NAME, card.name)
            .set(RATE_CARD.STATUS, card.status.code)
            .set(RATE_CARD.REFERENCE_LABEL, card.referenceLabel)
            .set(RATE_CARD.UNLISTED_TESTS, card.unlisted.code)
            .set(RATE_CARD.VERSION, card.version)
            .set(RATE_CARD.CREATED_AT, card.createdAt.atUtc())
            .set(RATE_CARD.CREATED_BY, by)
            .onConflictDoNothing()
            .execute() == 1

    /**
     * Saves [card]'s settings if it is still at [expectedVersion]; false when it has moved on. A
     * name another card took first throws [DuplicateKeyException].
     */
    fun update(
        card: RateCard,
        expectedVersion: Int,
        at: Instant,
        by: UUID?,
    ): Boolean =
        dsl
            .update(RATE_CARD)
            .set(RATE_CARD.NAME, card.name)
            .set(RATE_CARD.STATUS, card.status.code)
            .set(RATE_CARD.REFERENCE_LABEL, card.referenceLabel)
            .set(RATE_CARD.UNLISTED_TESTS, card.unlisted.code)
            .set(RATE_CARD.VERSION, card.version)
            .set(RATE_CARD.UPDATED_AT, at.atUtc())
            .set(RATE_CARD.UPDATED_BY, by)
            .where(RATE_CARD.ID.eq(card.id.value), RATE_CARD.KIND.ne(WALK_IN), RATE_CARD.VERSION.eq(expectedVersion))
            .execute() == 1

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
            .set(RATE_CARD_ITEM.AMOUNT_PAISE, price.amount?.value)
            .set(RATE_CARD_ITEM.EFFECTIVE_FROM, price.effectiveFrom.atUtc())
            .set(RATE_CARD_ITEM.SET_AT, setAt.atUtc())
            .set(RATE_CARD_ITEM.SET_BY, by)
            .execute()
    }

    /**
     * The price in effect at [at] of each test on [card], or of [tests] only: the latest to have
     * started, and of two that started together, the one set later. A test taken off the card is
     * left out.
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
        ).filterValues { it.amount != null }

    /** The next change scheduled after [at] for each test on [card], or for [tests] only, which may take it off. */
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
        order: SortField<*>,
    ): Map<UUID, Price> =
        dsl
            .select(RATE_CARD_ITEM.TEST_ID, RATE_CARD_ITEM.AMOUNT_PAISE, RATE_CARD_ITEM.EFFECTIVE_FROM)
            .distinctOn(RATE_CARD_ITEM.TEST_ID)
            .from(RATE_CARD_ITEM)
            .where(RATE_CARD_ITEM.RATE_CARD_ID.eq(card), starting)
            .and(if (tests == null) DSL.noCondition() else RATE_CARD_ITEM.TEST_ID.`in`(tests))
            .orderBy(RATE_CARD_ITEM.TEST_ID, order, RATE_CARD_ITEM.SET_AT.desc())
            .fetch()
            .associate { (test, amount, from) -> test to Price(amount?.let(::Paise), from.toInstant()) }

    private fun toCard(record: RateCardRecord): RateCard =
        RateCard(
            id = RateCardId(record.id),
            kind = RateCardKind.fromCode(record.kind),
            name = checkNotNull(record.name) { "A named card has a name" },
            status = RateCardStatus.fromCode(record.status),
            referenceLabel = record.referenceLabel,
            unlisted = UnlistedTests.fromCode(record.unlistedTests),
            version = record.version,
            createdAt = record.createdAt.toInstant(),
        )

    private companion object {
        const val WALK_IN = "walk_in"
    }
}
