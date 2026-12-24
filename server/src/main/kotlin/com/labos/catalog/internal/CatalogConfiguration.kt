package com.labos.catalog.internal

import com.labos.platform.EntitlementSet
import com.labos.platform.FeatureDefinition
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.StandardRole
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration(proxyBeanMethods = false)
internal class CatalogConfiguration {
    /**
     * Who maps the lab's tests, and who writes and approves them (implementation guide §8.4, §22.9,
     * ADR-037). Only the signatory, the lab's pathologist, approves, because a mapping, a test's
     * parameters and its reference ranges are clinical (CLAUDE.md). The catalogue holds no personal
     * data; keeping it is part of the lab's quality system, hence the purpose.
     */
    @Bean
    fun catalogPermissions(): PermissionSet =
        PermissionSet(
            "catalog",
            listOf(
                PermissionDefinition(
                    CatalogPermissions.VIEW,
                    setOf(Purpose.QUALITY),
                    setOf(StandardRole.LAB_ADMIN, StandardRole.SIGNATORY, StandardRole.QUALITY_MANAGER, StandardRole.TECHNOLOGIST),
                    support = true,
                ),
                PermissionDefinition(CatalogPermissions.IMPORT, setOf(Purpose.QUALITY), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(
                    CatalogPermissions.PROPOSE,
                    setOf(Purpose.QUALITY),
                    setOf(StandardRole.LAB_ADMIN, StandardRole.SIGNATORY),
                ),
                PermissionDefinition(CatalogPermissions.APPROVE, setOf(Purpose.QUALITY), setOf(StandardRole.SIGNATORY)),
                PermissionDefinition(
                    CatalogPermissions.VIEW_TESTS,
                    setOf(Purpose.QUALITY),
                    setOf(StandardRole.LAB_ADMIN, StandardRole.SIGNATORY, StandardRole.QUALITY_MANAGER, StandardRole.TECHNOLOGIST),
                    support = true,
                ),
                PermissionDefinition(
                    CatalogPermissions.EDIT_TESTS,
                    setOf(Purpose.QUALITY),
                    setOf(StandardRole.LAB_ADMIN, StandardRole.SIGNATORY),
                ),
                PermissionDefinition(CatalogPermissions.APPROVE_TESTS, setOf(Purpose.QUALITY), setOf(StandardRole.SIGNATORY)),
                // A panel only heads tests on the report (ADR-113): it changes none, so the lab admin keeps it.
                PermissionDefinition(CatalogPermissions.MANAGE_PANELS, setOf(Purpose.QUALITY), setOf(StandardRole.LAB_ADMIN)),
                // A package is commercial, not clinical (ADR-052): the lab admin keeps it.
                PermissionDefinition(CatalogPermissions.MANAGE_PACKAGES, setOf(Purpose.QUALITY), setOf(StandardRole.LAB_ADMIN)),
            ),
        )

    /** What plans include of the catalog module (plan §5.3): the test catalogue is part of the LIS. */
    @Bean
    fun catalogEntitlements(): EntitlementSet =
        EntitlementSet(
            "catalog",
            features =
                listOf(
                    FeatureDefinition(
                        CatalogFeatures.TESTS,
                        "The lab's tests, their versions and reference ranges, mapped to the base catalogue",
                    ),
                ),
        )
}

/** The catalog module's features. Every LIS plan includes [TESTS]; Comply doesn't (plan §5.3). */
internal object CatalogFeatures {
    const val TESTS = "catalog.tests"
}

internal object CatalogPermissions {
    const val VIEW = "catalog.mapping.view"
    const val IMPORT = "catalog.mapping.import"
    const val PROPOSE = "catalog.mapping.propose"
    const val APPROVE = "catalog.mapping.approve"
    const val VIEW_TESTS = "catalog.test.view"
    const val EDIT_TESTS = "catalog.test.edit"
    const val APPROVE_TESTS = "catalog.test.approve"
    const val MANAGE_PANELS = "catalog.panel.manage"
    const val MANAGE_PACKAGES = "catalog.package.manage"
}
