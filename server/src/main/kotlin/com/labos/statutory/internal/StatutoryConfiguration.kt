package com.labos.statutory.internal

import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.StandardRole
import com.labos.platform.TenantExportPart
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Who keeps the biomedical-waste register (ADR-109). It is a duty in law, so it belongs to no plan
 * feature: every plan has it (plan §5.2).
 */
@Configuration(proxyBeanMethods = false)
internal class StatutoryConfiguration {
    /** Whoever closes and hands over bags records them; the quality manager and the lab admin also strike out a wrong entry. */
    @Bean
    fun statutoryPermissions(): PermissionSet {
        val keepers = setOf(StandardRole.QUALITY_MANAGER, StandardRole.LAB_ADMIN)
        val recorders = keepers + setOf(StandardRole.PHLEBOTOMIST, StandardRole.TECHNOLOGIST)
        val statutory = setOf(Purpose.STATUTORY)
        return PermissionSet(
            "statutory",
            listOf(
                PermissionDefinition(StatutoryPermissions.VIEW_WASTE, statutory, recorders, support = true),
                PermissionDefinition(StatutoryPermissions.RECORD_WASTE, statutory, recorders),
                PermissionDefinition(StatutoryPermissions.CORRECT_WASTE, statutory, keepers),
            ),
        )
    }

    /** Statutory's share of the tenant export (ADR-091): its tables. */
    @Bean
    fun statutoryExportPart(): TenantExportPart = TenantExportPart(module = "statutory", schema = "statutory")
}

internal object StatutoryPermissions {
    const val VIEW_WASTE = "statutory.waste.view"
    const val RECORD_WASTE = "statutory.waste.record"
    const val CORRECT_WASTE = "statutory.waste.correct"
}
