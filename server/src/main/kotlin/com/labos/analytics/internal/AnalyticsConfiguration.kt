package com.labos.analytics.internal

import com.labos.platform.EntitlementSet
import com.labos.platform.FeatureDefinition
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.StandardRole
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration(proxyBeanMethods = false)
internal class AnalyticsConfiguration {
    /**
     * Who sees what (ADR-086). The bench, signatories, the quality manager and the lab admin watch the
     * TAT board to get results out in time; the quality manager and the lab admin read MIS.
     */
    @Bean
    fun analyticsPermissions(): PermissionSet {
        val bench = setOf(StandardRole.TECHNOLOGIST, StandardRole.SIGNATORY, StandardRole.QUALITY_MANAGER, StandardRole.LAB_ADMIN)
        val managers = setOf(StandardRole.QUALITY_MANAGER, StandardRole.LAB_ADMIN)
        return PermissionSet(
            "analytics",
            listOf(
                PermissionDefinition(AnalyticsPermissions.VIEW_TAT, setOf(Purpose.CARE), bench, support = true),
                PermissionDefinition(AnalyticsPermissions.VIEW_MIS, setOf(Purpose.QUALITY), managers, support = true),
            ),
        )
    }

    /** What plans include of the analytics module: every LIS plan includes each feature (plan §5.3). */
    @Bean
    fun analyticsEntitlements(): EntitlementSet =
        EntitlementSet(
            "analytics",
            features =
                listOf(
                    FeatureDefinition(AnalyticsFeatures.TAT, "The TAT board: tests not yet authorised against their turnaround targets"),
                    FeatureDefinition(
                        AnalyticsFeatures.MIS,
                        "Basic MIS: registrations, collections, pending reports, turnaround, rejections, critical calls and QC",
                    ),
                ),
        )
}

/** The analytics module's features. Every LIS plan includes them; Comply doesn't. */
internal object AnalyticsFeatures {
    const val TAT = "analytics.tat"
    const val MIS = "analytics.mis"
}

internal object AnalyticsPermissions {
    const val VIEW_TAT = "analytics.tat.view"
    const val VIEW_MIS = "analytics.mis.view"
}
