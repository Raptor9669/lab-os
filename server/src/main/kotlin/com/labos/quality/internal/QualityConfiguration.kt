package com.labos.quality.internal

import com.labos.platform.EntitlementSet
import com.labos.platform.FeatureDefinition
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.StandardRole
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration(proxyBeanMethods = false)
internal class QualityConfiguration {
    /**
     * Who works with internal QC (ADR-083). The bench, the quality manager and the lab admin see it;
     * technologists, signatories and the quality manager record runs; setting up materials, targets
     * and rules, and resolving violations, is clinical judgement, so signatories' and the quality
     * manager's.
     */
    @Bean
    fun qualityPermissions(): PermissionSet {
        val viewers = setOf(StandardRole.TECHNOLOGIST, StandardRole.SIGNATORY, StandardRole.QUALITY_MANAGER, StandardRole.LAB_ADMIN)
        val recorders = setOf(StandardRole.TECHNOLOGIST, StandardRole.SIGNATORY, StandardRole.QUALITY_MANAGER)
        val judges = setOf(StandardRole.SIGNATORY, StandardRole.QUALITY_MANAGER)
        val quality = setOf(Purpose.QUALITY)
        return PermissionSet(
            "quality",
            listOf(
                PermissionDefinition(QualityPermissions.VIEW, quality, viewers),
                PermissionDefinition(QualityPermissions.RECORD, quality, recorders),
                PermissionDefinition(QualityPermissions.CONFIGURE, quality, judges),
                PermissionDefinition(QualityPermissions.RESOLVE, quality, judges),
            ),
        )
    }

    /** What plans include of the quality module: every LIS plan includes [QualityFeatures.QC] (plan §5.3). */
    @Bean
    fun qualityEntitlements(): EntitlementSet =
        EntitlementSet(
            "quality",
            features = listOf(FeatureDefinition(QualityFeatures.QC, "Internal QC: Levey-Jennings charts, Westgard rules and the QC gate")),
        )
}

/** The quality module's features. Every LIS plan includes [QC]; Comply doesn't. */
internal object QualityFeatures {
    const val QC = "quality.qc"
}

internal object QualityPermissions {
    const val VIEW = "quality.qc.view"
    const val RECORD = "quality.qc.record"
    const val CONFIGURE = "quality.qc.configure"
    const val RESOLVE = "quality.violation.resolve"
}
