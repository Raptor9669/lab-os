package com.labos.results.internal

import com.labos.platform.EntitlementSet
import com.labos.platform.FeatureDefinition
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.StandardRole
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration(proxyBeanMethods = false)
internal class ResultsConfiguration {
    /**
     * Who works with results (implementation guide §8.4, ADR-044). The bench sees them, and the lab
     * admin with it; values are entered and validated technically by technologists and signatories,
     * who are qualified to judge them. Whoever is on the bench logs calls about critical values, and
     * the lab admin sets the time they must be made in (ADR-068). The values of a sensitive test are
     * seen only by those who enter and validate them (ADR-079). The lab admin imports the lab's
     * earlier results (ADR-093). A signatory, who approves reference ranges, approves reading earlier
     * results against a corrected one (ADR-145).
     */
    @Bean
    fun resultsPermissions(): PermissionSet {
        val bench = setOf(StandardRole.TECHNOLOGIST, StandardRole.SIGNATORY, StandardRole.LAB_ADMIN)
        val qualified = setOf(StandardRole.TECHNOLOGIST, StandardRole.SIGNATORY)
        val care = setOf(Purpose.CARE)
        return PermissionSet(
            "results",
            listOf(
                PermissionDefinition(ResultsPermissions.VIEW, care, bench, support = true),
                PermissionDefinition(ResultsPermissions.VIEW_SENSITIVE, care, qualified),
                PermissionDefinition(ResultsPermissions.RECORD, care, qualified),
                PermissionDefinition(ResultsPermissions.VALIDATE, care, qualified),
                PermissionDefinition(ResultsPermissions.DECIDE_REFLEX, care, setOf(StandardRole.SIGNATORY)),
                PermissionDefinition(ResultsPermissions.CORRECT_RANGES, care, setOf(StandardRole.SIGNATORY)),
                PermissionDefinition(ResultsPermissions.LOG_CRITICAL_CALL, care, bench),
                PermissionDefinition(ResultsPermissions.MANAGE_CRITICAL_POLICY, care, setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(ResultsPermissions.IMPORT_HISTORY, care, setOf(StandardRole.LAB_ADMIN)),
            ),
        )
    }

    /** What plans include of the results module: every LIS plan includes [ResultsFeatures.RESULTS]. */
    @Bean
    fun resultsEntitlements(): EntitlementSet =
        EntitlementSet(
            "results",
            features = listOf(FeatureDefinition(ResultsFeatures.RESULTS, "Results: values, flags and technical validation")),
        )
}

/** The results module's features. Every LIS plan includes [RESULTS]; Comply doesn't. */
internal object ResultsFeatures {
    const val RESULTS = "results.results"
}

internal object ResultsPermissions {
    const val VIEW = "results.result.view"
    const val VIEW_SENSITIVE = "results.result.view-sensitive"
    const val RECORD = "results.result.record"
    const val VALIDATE = "results.result.validate"

    /** Approving a reflex test, which orders it, or declining it (ADR-112). */
    const val DECIDE_REFLEX = "results.reflex-order.decide"

    /** Seeing which results a corrected reference range changes, and having them read again (ADR-145). */
    const val CORRECT_RANGES = "results.range-correction.approve"
    const val LOG_CRITICAL_CALL = "results.critical-call.log"
    const val MANAGE_CRITICAL_POLICY = "results.critical-policy.manage"

    /** Importing the lab's earlier results from its old LIS (ADR-093). */
    const val IMPORT_HISTORY = "results.history.import"
}
