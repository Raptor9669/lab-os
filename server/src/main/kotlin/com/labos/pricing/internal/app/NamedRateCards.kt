package com.labos.pricing.internal.app

import com.labos.catalog.PackageId
import com.labos.catalog.TestId
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Paise
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaleVersion
import com.labos.platform.nowMicros
import com.labos.pricing.RateCardId
import com.labos.pricing.RateCardKind
import com.labos.pricing.internal.PricingFeatures
import com.labos.pricing.internal.PricingPermissions
import com.labos.pricing.internal.db.RateCardRepository
import com.labos.pricing.internal.domain.CardPrices
import com.labos.pricing.internal.domain.InvalidRateCard
import com.labos.pricing.internal.domain.PackageRateItem
import com.labos.pricing.internal.domain.Price
import com.labos.pricing.internal.domain.PriceRules
import com.labos.pricing.internal.domain.RateCard
import com.labos.pricing.internal.domain.RateCardRules
import com.labos.pricing.internal.domain.RateCardSettings
import com.labos.pricing.internal.domain.RateCardStatus
import com.labos.pricing.internal.domain.RateItem
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate

/** A named card with every test and package the lab can order at its price on it. */
internal data class RateCardDetails(
    val card: RateCard,
    val prices: CardPrices,
)

/**
 * The lab's rate cards for schemes, companies, B2B clients and camps (REQ-PRIC-004, ADR-051): the
 * lab admin makes them, changes or retires them, and sets and withdraws their prices, each audited.
 * Everyone on staff sees them, so the desk can price a visit on one.
 */
@Service
internal class NamedRateCards(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val cards: RateCardRepository,
    private val items: CardItems,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** The lab's cards by name, those with [status] only when given. */
    @Transactional(readOnly = true)
    fun list(status: RateCardStatus?): List<RateCard> {
        viewing()
        return cards.findAll(status)
    }

    /** Card [id] with every test and package the lab can order at its price on it now. */
    @Transactional(readOnly = true)
    fun get(id: RateCardId): RateCardDetails {
        viewing()
        val card = found(id)
        return RateCardDetails(card, items.of(card.id.value, clock.nowMicros()))
    }

    /** Makes a card of [kind] with [settings], active and with no prices yet. */
    @Transactional
    fun create(
        kind: RateCardKind,
        settings: RateCardSettings,
    ): RateCardDetails {
        managing()
        if (kind == RateCardKind.WALK_IN) throw InvalidRateCard(listOf(FieldError("kind", "Unknown")))
        val checked = RateCardRules.checked(settings)
        if (cards.nameTaken(checked.name)) throw nameTaken()
        val now = clock.nowMicros()
        val card =
            RateCard(
                id = RateCardId(Ids.new()),
                kind = kind,
                name = checked.name,
                status = RateCardStatus.ACTIVE,
                referenceLabel = checked.referenceLabel,
                unlisted = checked.unlisted,
                onCredit = checked.onCredit,
                client = checked.client,
                creditLimit = checked.creditLimit,
                version = 0,
                createdAt = now,
            )
        if (!cards.insert(card, ActorContext.current().userId?.value)) throw nameTaken()
        recorded("pricing.rate-card.created", card)
        return RateCardDetails(card, items.of(card.id.value, now))
    }

    /** Changes card [id]'s [settings] and [status], if it is still at [expectedVersion]. */
    @Transactional
    fun change(
        id: RateCardId,
        expectedVersion: Int,
        settings: RateCardSettings,
        status: RateCardStatus,
    ): RateCardDetails {
        managing()
        val card = found(id)
        val checked = RateCardRules.checked(settings)
        if (card.version != expectedVersion) throw StaleVersion()
        if (cards.nameTaken(checked.name, except = id)) throw nameTaken()
        val changed =
            card.copy(
                name = checked.name,
                referenceLabel = checked.referenceLabel,
                unlisted = checked.unlisted,
                onCredit = checked.onCredit,
                client = checked.client,
                creditLimit = checked.creditLimit,
                status = status,
                version = expectedVersion + 1,
            )
        val now = clock.nowMicros()
        val saved =
            try {
                cards.update(changed, expectedVersion, now, ActorContext.current().userId?.value)
            } catch (_: DuplicateKeyException) {
                throw nameTaken()
            }
        if (!saved) throw StaleVersion()
        recorded(if (status != card.status && status == RateCardStatus.RETIRED) RETIRED else CHANGED, changed)
        return RateCardDetails(changed, items.of(changed.id.value, now))
    }

    /** Sets [test]'s price on card [id] to [amount] from now or, given a later day, from its start in IST. */
    @Transactional
    fun setPrice(
        id: RateCardId,
        test: TestId,
        amount: Paise,
        effectiveOn: LocalDate?,
    ): RateItem {
        managing()
        PriceRules.check(amount)
        val card = found(id)
        val now = clock.nowMicros()
        return items.change(card.id.value, test, Price(amount, PriceRules.start(effectiveOn, now)), now)
    }

    /** Sets [pkg]'s price on card [id] to [amount] from now or, given a later day, from its start in IST. */
    @Transactional
    fun setPackagePrice(
        id: RateCardId,
        pkg: PackageId,
        amount: Paise,
        effectiveOn: LocalDate?,
    ): PackageRateItem {
        managing()
        PriceRules.check(amount)
        val card = found(id)
        val now = clock.nowMicros()
        return items.change(card.id.value, pkg, Price(amount, PriceRules.start(effectiveOn, now)), now)
    }

    /** Takes [pkg] off card [id] from now or, given a later day, from its start in IST. */
    @Transactional
    fun withdrawPackage(
        id: RateCardId,
        pkg: PackageId,
        effectiveOn: LocalDate?,
    ): PackageRateItem {
        managing()
        val card = found(id)
        val now = clock.nowMicros()
        return items.change(card.id.value, pkg, Price(amount = null, PriceRules.start(effectiveOn, now)), now)
    }

    /** Takes [test] off card [id] from now or, given a later day, from its start in IST. */
    @Transactional
    fun withdraw(
        id: RateCardId,
        test: TestId,
        effectiveOn: LocalDate?,
    ): RateItem {
        managing()
        val card = found(id)
        val now = clock.nowMicros()
        return items.change(card.id.value, test, Price(amount = null, PriceRules.start(effectiveOn, now)), now)
    }

    private fun viewing() {
        entitlements.requireReadable(PricingFeatures.RATES)
        policy.require(PricingPermissions.VIEW_RATES, Purpose.BILLING)
    }

    private fun managing() {
        entitlements.require(PricingFeatures.RATES)
        policy.require(PricingPermissions.MANAGE_RATES, Purpose.BILLING)
    }

    private fun found(id: RateCardId): RateCard = cards.find(id) ?: throw ResourceNotFound("rate-card")

    private fun nameTaken() = InvalidRateCard(listOf(FieldError(RateCardRules.NAME, "Taken")))

    private fun recorded(
        action: String,
        card: RateCard,
    ) {
        auditLog.record(
            AuditEntry(
                action,
                CardItems.ENTITY,
                card.id.value,
                Purpose.BILLING,
                detail =
                    mapOf(
                        "kind" to card.kind.code,
                        "name" to card.name,
                        "status" to card.status.code,
                        "unlisted" to card.unlisted.code,
                        "asksReference" to (card.referenceLabel != null),
                        "onCredit" to card.onCredit,
                        "namesClient" to (card.client != null),
                        "creditLimitPaise" to card.creditLimit?.value,
                    ),
            ),
        )
    }

    private companion object {
        const val CHANGED = "pricing.rate-card.changed"
        const val RETIRED = "pricing.rate-card.retired"
    }
}
