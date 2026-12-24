package com.labos.pricing.internal.web

import com.labos.catalog.PackageId
import com.labos.catalog.TestId
import com.labos.platform.ETags
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Paise
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.execute
import com.labos.pricing.RateCardId
import com.labos.pricing.internal.PricingPermissions
import com.labos.pricing.internal.app.NamedRateCards
import com.labos.pricing.internal.app.RateCardDetails
import com.labos.pricing.internal.web.api.RateCardsApi
import com.labos.pricing.internal.web.api.model.NewPackagePrice
import com.labos.pricing.internal.web.api.model.NewPrice
import com.labos.pricing.internal.web.api.model.NewRateCard
import com.labos.pricing.internal.web.api.model.PackageRateItem
import com.labos.pricing.internal.web.api.model.PackageWithdrawal
import com.labos.pricing.internal.web.api.model.PriceWithdrawal
import com.labos.pricing.internal.web.api.model.RateCardChange
import com.labos.pricing.internal.web.api.model.RateCardList
import com.labos.pricing.internal.web.api.model.RateCardStatus
import com.labos.pricing.internal.web.api.model.RateItem
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.util.UUID
import com.labos.pricing.internal.web.api.model.RateCardDetails as RateCardDetailsView

/** The lab's rate cards for schemes, companies, B2B clients and camps (contract: contracts/openapi/pricing/pricing.yaml, ADR-051). */
@RestController
internal class RateCardController(
    private val rateCards: NamedRateCards,
    private val idempotency: Idempotency,
) : RateCardsApi {
    @Requires(PricingPermissions.VIEW_RATES, Purpose.BILLING)
    override fun listRateCards(status: RateCardStatus?): ResponseEntity<RateCardList> =
        ResponseEntity.ok(RateCardList(rateCards.list(status?.toStatus()).map { it.toSummaryView() }))

    @Requires(PricingPermissions.MANAGE_RATES, Purpose.BILLING)
    override fun createRateCard(
        idempotencyKey: UUID,
        newRateCard: NewRateCard,
    ): ResponseEntity<RateCardDetailsView> =
        idempotency
            .execute(idempotencyKey, CREATE_OPERATION, newRateCard) {
                val settings =
                    settings(
                        newRateCard.name,
                        newRateCard.referenceLabel,
                        newRateCard.unlistedTests,
                        newRateCard.onCredit,
                        newRateCard.client,
                        newRateCard.creditLimitPaise,
                    )
                IdempotentResponse.created(rateCards.create(newRateCard.kind.toKind(), settings).toView())
            }.toResponseEntity { card ->
                location(URI.create("$RATE_CARDS/${card.id}")).header(HttpHeaders.ETAG, ETags.of(card.version))
            }

    @Requires(PricingPermissions.VIEW_RATES, Purpose.BILLING)
    override fun getRateCard(rateCardId: UUID): ResponseEntity<RateCardDetailsView> = respond(rateCards.get(RateCardId(rateCardId)))

    @Requires(PricingPermissions.MANAGE_RATES, Purpose.BILLING)
    override fun changeRateCard(
        rateCardId: UUID,
        ifMatch: String,
        rateCardChange: RateCardChange,
    ): ResponseEntity<RateCardDetailsView> =
        respond(
            rateCards.change(
                RateCardId(rateCardId),
                ETags.expectedVersion(ifMatch),
                settings(
                    rateCardChange.name,
                    rateCardChange.referenceLabel,
                    rateCardChange.unlistedTests,
                    rateCardChange.onCredit,
                    rateCardChange.client,
                    rateCardChange.creditLimitPaise,
                ),
                rateCardChange.status.toStatus(),
            ),
        )

    @Requires(PricingPermissions.MANAGE_RATES, Purpose.BILLING)
    override fun setRateCardPrice(
        rateCardId: UUID,
        idempotencyKey: UUID,
        newPrice: NewPrice,
    ): ResponseEntity<RateItem> =
        idempotency
            .execute(idempotencyKey, SET_OPERATION, newPrice) {
                IdempotentResponse.created(
                    rateCards
                        .setPrice(RateCardId(rateCardId), TestId(newPrice.testId), Paise(newPrice.amountPaise), newPrice.effectiveOn)
                        .toView(),
                )
            }.toResponseEntity()

    @Requires(PricingPermissions.MANAGE_RATES, Purpose.BILLING)
    override fun withdrawRateCardPrice(
        rateCardId: UUID,
        idempotencyKey: UUID,
        priceWithdrawal: PriceWithdrawal,
    ): ResponseEntity<RateItem> =
        idempotency
            .execute(idempotencyKey, WITHDRAW_OPERATION, priceWithdrawal) {
                IdempotentResponse.created(
                    rateCards.withdraw(RateCardId(rateCardId), TestId(priceWithdrawal.testId), priceWithdrawal.effectiveOn).toView(),
                )
            }.toResponseEntity()

    @Requires(PricingPermissions.MANAGE_RATES, Purpose.BILLING)
    override fun setRateCardPackagePrice(
        rateCardId: UUID,
        idempotencyKey: UUID,
        newPackagePrice: NewPackagePrice,
    ): ResponseEntity<PackageRateItem> =
        idempotency
            .execute(idempotencyKey, SET_PACKAGE_OPERATION, newPackagePrice) {
                IdempotentResponse.created(
                    rateCards
                        .setPackagePrice(
                            RateCardId(rateCardId),
                            PackageId(newPackagePrice.packageId),
                            Paise(newPackagePrice.amountPaise),
                            newPackagePrice.effectiveOn,
                        ).toView(),
                )
            }.toResponseEntity()

    @Requires(PricingPermissions.MANAGE_RATES, Purpose.BILLING)
    override fun withdrawRateCardPackagePrice(
        rateCardId: UUID,
        idempotencyKey: UUID,
        packageWithdrawal: PackageWithdrawal,
    ): ResponseEntity<PackageRateItem> =
        idempotency
            .execute(idempotencyKey, WITHDRAW_PACKAGE_OPERATION, packageWithdrawal) {
                IdempotentResponse.created(
                    rateCards
                        .withdrawPackage(RateCardId(rateCardId), PackageId(packageWithdrawal.packageId), packageWithdrawal.effectiveOn)
                        .toView(),
                )
            }.toResponseEntity()

    private fun respond(details: RateCardDetails): ResponseEntity<RateCardDetailsView> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, ETags.of(details.card.version)).body(details.toView())

    private companion object {
        const val RATE_CARDS = "/api/v1/pricing/rate-cards"
        const val CREATE_OPERATION = "pricing.rate-card.create"
        const val SET_OPERATION = "pricing.rate-card.price.set"
        const val WITHDRAW_OPERATION = "pricing.rate-card.price.withdraw"
        const val SET_PACKAGE_OPERATION = "pricing.rate-card.package-price.set"
        const val WITHDRAW_PACKAGE_OPERATION = "pricing.rate-card.package-price.withdraw"
    }
}
