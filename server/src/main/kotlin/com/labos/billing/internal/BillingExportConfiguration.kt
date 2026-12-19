package com.labos.billing.internal

import com.labos.platform.TenantExportPart
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** Billing's share of the tenant export (ADR-091): its tables. */
@Configuration(proxyBeanMethods = false)
internal class BillingExportConfiguration {
    @Bean
    fun billingExportPart(): TenantExportPart =
        TenantExportPart("billing", "billing")
}
