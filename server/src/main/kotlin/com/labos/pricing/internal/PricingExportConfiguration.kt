package com.labos.pricing.internal

import com.labos.platform.TenantExportPart
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** Pricing's share of the tenant export (ADR-091): its tables. */
@Configuration(proxyBeanMethods = false)
internal class PricingExportConfiguration {
    @Bean
    fun pricingExportPart(): TenantExportPart =
        TenantExportPart("pricing", "pricing")
}
