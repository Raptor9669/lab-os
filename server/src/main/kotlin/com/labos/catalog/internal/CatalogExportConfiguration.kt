package com.labos.catalog.internal

import com.labos.platform.TenantExportPart
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** Catalog's share of the tenant export (ADR-091): its tables. */
@Configuration(proxyBeanMethods = false)
internal class CatalogExportConfiguration {
    @Bean
    fun catalogExportPart(): TenantExportPart =
        TenantExportPart("catalog", "catalog")
}
