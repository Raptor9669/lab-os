package com.labos.pricing.internal

import com.labos.platform.EntitlementSet
import com.labos.platform.FeatureDefinition
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.StandardRole
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration(proxyBeanMethods = false)
internal class PricingConfiguration {
    /**
     * Who sees the rates, quotes, and sets prices (implementation guide §8.4, ADR-038, ADR-051).
     * Everyone on staff sees the rate cards, so anyone can print a site's rate list and the desk can
     * price a visit on a card; whoever makes visits, accounts and the admin quote (ADR-148); only the admin makes cards and
     * sets prices.
     */
    @Bean
    fun pricingPermissions(): PermissionSet =
        PermissionSet(
            "pricing",
            listOf(
                PermissionDefinition(PricingPermissions.VIEW_RATES, setOf(Purpose.BILLING), StandardRole.entries.toSet(), support = true),
                PermissionDefinition(PricingPermissions.MANAGE_RATES, setOf(Purpose.BILLING), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(
                    PricingPermissions.QUOTE,
                    setOf(Purpose.BILLING),
                    setOf(StandardRole.FRONT_DESK, StandardRole.PHLEBOTOMIST, StandardRole.ACCOUNTS, StandardRole.LAB_ADMIN),
                    support = true,
                ),
            ),
        )

    /** What plans include of the pricing module (plan §5.3): rate cards are part of the LIS. */
    @Bean
    fun pricingEntitlements(): EntitlementSet =
        EntitlementSet(
            "pricing",
            features = listOf(FeatureDefinition(PricingFeatures.RATES, "Rate cards, quotes and each site's rate list")),
        )
}

/** The pricing module's features. Every LIS plan includes [RATES]; Comply doesn't (plan §5.3). */
internal object PricingFeatures {
    const val RATES = "pricing.rates"
}

internal object PricingPermissions {
    const val VIEW_RATES = "pricing.rate.view"
    const val MANAGE_RATES = "pricing.rate.manage"
    const val QUOTE = "pricing.quote.view"
}
