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
     * Who sees the rates, quotes, and sets prices (implementation guide §8.4, ADR-038). Everyone on
     * staff sees the rates, so anyone can print a site's rate list; the desk, accounts and the
     * admin quote; only the admin sets prices.
     */
    @Bean
    fun pricingPermissions(): PermissionSet =
        PermissionSet(
            "pricing",
            listOf(
                PermissionDefinition(PricingPermissions.VIEW_RATES, setOf(Purpose.BILLING), StandardRole.entries.toSet()),
                PermissionDefinition(PricingPermissions.MANAGE_RATES, setOf(Purpose.BILLING), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(
                    PricingPermissions.QUOTE,
                    setOf(Purpose.BILLING),
                    setOf(StandardRole.FRONT_DESK, StandardRole.ACCOUNTS, StandardRole.LAB_ADMIN),
                ),
            ),
        )

    /** What plans include of the pricing module (plan §5.3): the walk-in rate card is part of the LIS. */
    @Bean
    fun pricingEntitlements(): EntitlementSet =
        EntitlementSet(
            "pricing",
            features = listOf(FeatureDefinition(PricingFeatures.RATES, "The walk-in rate card, quotes and each site's rate list")),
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
