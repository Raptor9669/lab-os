package com.labos.consent.internal

import com.labos.platform.TenantExportPart
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Consent's share of the tenant export (ADR-091): its tables, less the hashes of invitation and
 * privacy-link tokens and of mobile check codes.
 */
@Configuration(proxyBeanMethods = false)
internal class ConsentExportConfiguration {
    @Bean
    fun consentExportPart(): TenantExportPart =
        TenantExportPart(
            "consent",
            "consent",
            excludedColumns =
                setOf(
                    "invitation.token_hash",
                    "mobile_check.code_hash",
                    "privacy_link.token_hash",
                ),
        )
}
