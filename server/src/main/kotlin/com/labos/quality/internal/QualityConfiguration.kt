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
     * manager's. The quality manager and the lab admin keep the lab's accreditations, and run and
     * review LIS verifications; signatories see both (ADR-084, ADR-085). The quality manager and the
     * lab admin run parallel-run comparisons, and they and signatories explain the differences (ADR-094).
     */
    @Bean
    fun qualityPermissions(): PermissionSet {
        val viewers = setOf(StandardRole.TECHNOLOGIST, StandardRole.SIGNATORY, StandardRole.QUALITY_MANAGER, StandardRole.LAB_ADMIN)
        val recorders = setOf(StandardRole.TECHNOLOGIST, StandardRole.SIGNATORY, StandardRole.QUALITY_MANAGER)
        val judges = setOf(StandardRole.SIGNATORY, StandardRole.QUALITY_MANAGER)
        val accreditationViewers = setOf(StandardRole.SIGNATORY, StandardRole.QUALITY_MANAGER, StandardRole.LAB_ADMIN)
        val accreditationKeepers = setOf(StandardRole.QUALITY_MANAGER, StandardRole.LAB_ADMIN)
        val quality = setOf(Purpose.QUALITY)
        return PermissionSet(
            "quality",
            listOf(
                PermissionDefinition(QualityPermissions.VIEW, quality, viewers, support = true),
                PermissionDefinition(QualityPermissions.RECORD, quality, recorders),
                PermissionDefinition(QualityPermissions.CONFIGURE, quality, judges),
                PermissionDefinition(QualityPermissions.RESOLVE, quality, judges),
                PermissionDefinition(QualityPermissions.VIEW_ACCREDITATIONS, quality, accreditationViewers, support = true),
                PermissionDefinition(QualityPermissions.MANAGE_ACCREDITATIONS, quality, accreditationKeepers),
                PermissionDefinition(QualityPermissions.VIEW_VERIFICATIONS, quality, accreditationViewers, support = true),
                PermissionDefinition(QualityPermissions.RUN_VERIFICATIONS, quality, accreditationKeepers),
                PermissionDefinition(QualityPermissions.RUN_PARALLEL_RUNS, quality, accreditationKeepers),
                PermissionDefinition(QualityPermissions.EXPLAIN_DIFFERENCES, quality, accreditationViewers),
            ),
        )
    }

    /** What plans include of the quality module: every LIS plan includes each feature (plan §5.3). */
    @Bean
    fun qualityEntitlements(): EntitlementSet =
        EntitlementSet(
            "quality",
            features =
                listOf(
                    FeatureDefinition(
                        QualityFeatures.QC,
                        "Internal QC: Levey-Jennings charts, Westgard rules and the QC gate; and the parallel-run comparison",
                        comesWith = RESULTS,
                    ),
                    FeatureDefinition(
                        QualityFeatures.ACCREDITATION,
                        "NABL symbol control: accreditations, their scope and what reports claim",
                        comesWith = RESULTS,
                    ),
                    FeatureDefinition(
                        QualityFeatures.LIS_VERIFICATION,
                        "LIS verification: the analyzer's, stored and printed values compared every six months",
                        comesWith = RESULTS,
                    ),
                ),
        )
}

/** The feature QC, accreditation and LIS verification come with: a lab that reports results needs them to stay legal (ADR-146). */
private const val RESULTS = "results.results"

/** The quality module's features. Every LIS plan includes them; Comply doesn't. */
internal object QualityFeatures {
    const val QC = "quality.qc"
    const val ACCREDITATION = "quality.accreditation"
    const val LIS_VERIFICATION = "quality.lis-verification"
}

internal object QualityPermissions {
    const val VIEW = "quality.qc.view"
    const val RECORD = "quality.qc.record"
    const val CONFIGURE = "quality.qc.configure"
    const val RESOLVE = "quality.violation.resolve"
    const val VIEW_ACCREDITATIONS = "quality.accreditation.view"
    const val MANAGE_ACCREDITATIONS = "quality.accreditation.manage"
    const val VIEW_VERIFICATIONS = "quality.lis-verification.view"
    const val RUN_VERIFICATIONS = "quality.lis-verification.run"

    /** Running a parallel-run comparison (ADR-094). */
    const val RUN_PARALLEL_RUNS = "quality.parallel-run.run"

    /** Seeing parallel-run comparisons and explaining their differences (ADR-094). */
    const val EXPLAIN_DIFFERENCES = "quality.parallel-run.explain"
}
