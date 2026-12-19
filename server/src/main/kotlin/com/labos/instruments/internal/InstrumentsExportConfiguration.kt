package com.labos.instruments.internal

import com.labos.platform.TenantExportPart
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** Instruments's share of the tenant export (ADR-091): its tables. */
@Configuration(proxyBeanMethods = false)
internal class InstrumentsExportConfiguration {
    @Bean
    fun instrumentsExportPart(): TenantExportPart =
        TenantExportPart("instruments", "instruments")
}
