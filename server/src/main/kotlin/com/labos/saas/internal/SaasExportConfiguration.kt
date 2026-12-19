package com.labos.saas.internal

import com.labos.platform.TenantExportPart
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** Saas's share of the tenant export (ADR-091): its tables, less support sessions' entry hashes. */
@Configuration(proxyBeanMethods = false)
internal class SaasExportConfiguration {
    @Bean
    fun saasExportPart(): TenantExportPart =
        TenantExportPart(
            "saas",
            "saas",
            excludedColumns =
                setOf(
                    "support_session.entry_hash",
                ),
        )
}
