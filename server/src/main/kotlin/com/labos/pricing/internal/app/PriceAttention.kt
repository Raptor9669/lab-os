package com.labos.pricing.internal.app

import com.labos.platform.AttentionItem
import com.labos.platform.AttentionKind
import com.labos.platform.AttentionSource
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.pricing.internal.PricingFeatures
import com.labos.pricing.internal.PricingPermissions
import com.labos.pricing.internal.db.Priced
import com.labos.pricing.internal.db.RateCardRepository
import org.springframework.stereotype.Component
import java.time.Clock

/** A lab with no walk-in price can take no order (REQ-PLAT-032, ADR-150). */
@Component
internal class PriceAttention(
    private val policy: Policy,
    private val entitlements: Entitlements,
    private val cards: RateCardRepository,
    private val clock: Clock,
) : AttentionSource {
    override fun items(): List<AttentionItem> {
        if (!policy.allows(PricingPermissions.MANAGE_RATES) || !entitlements.includes(PricingFeatures.RATES)) return emptyList()
        val priced = cards.walkInCard()?.let { cards.currentPrices(Priced.TEST, it, clock.instant()).isNotEmpty() } ?: false
        return listOf(AttentionItem(AttentionKind.SET_UP_PRICES, if (priced) 0 else 1))
    }
}
