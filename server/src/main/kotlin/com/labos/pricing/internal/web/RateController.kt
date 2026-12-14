package com.labos.pricing.internal.web

import com.labos.catalog.TestId
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Paise
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.execute
import com.labos.pricing.internal.PricingPermissions
import com.labos.pricing.internal.app.RateCards
import com.labos.pricing.internal.web.api.RatesApi
import com.labos.pricing.internal.web.api.model.NewPrice
import com.labos.pricing.internal.web.api.model.RateCard
import com.labos.pricing.internal.web.api.model.RateItem
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** The walk-in rate card (contract: contracts/openapi/pricing/pricing.yaml, ADR-038). */
@RestController
internal class RateController(
    private val rateCards: RateCards,
    private val idempotency: Idempotency,
) : RatesApi {
    @Requires(PricingPermissions.VIEW_RATES, Purpose.BILLING)
    override fun getWalkInRates(): ResponseEntity<RateCard> = ResponseEntity.ok(RateCard(rateCards.walkIn().map { it.toView() }))

    @Requires(PricingPermissions.MANAGE_RATES, Purpose.BILLING)
    override fun setWalkInPrice(
        idempotencyKey: UUID,
        newPrice: NewPrice,
    ): ResponseEntity<RateItem> =
        idempotency
            .execute(idempotencyKey, SET_OPERATION, newPrice) {
                IdempotentResponse.created(
                    rateCards.setPrice(TestId(newPrice.testId), Paise(newPrice.amountPaise), newPrice.effectiveOn).toView(),
                )
            }.toResponseEntity()

    private companion object {
        const val SET_OPERATION = "pricing.price.set"
    }
}
