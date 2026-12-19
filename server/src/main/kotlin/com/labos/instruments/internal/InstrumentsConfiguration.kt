package com.labos.instruments.internal

import com.labos.platform.EntitlementSet
import com.labos.platform.FeatureDefinition
import com.labos.platform.LimitDefinition
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.StandardRole
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(InstrumentsProperties::class)
internal class InstrumentsConfiguration {
    /**
     * Who works with analyzers (implementation guide §8.4, ADR-043). The lab admin sets up
     * analyzers and drafts their mappings; a signatory approves mappings and interface
     * validations. The bench and the quality manager see analyzers, for the lab's quality, and
     * what they sent, for patients' care; technologists and signatories resolve the unmatched queue,
     * since naming a result's sample is a judgement about a patient's result (REQ-INST-011).
     */
    @Bean
    fun instrumentsPermissions(): PermissionSet {
        val bench = setOf(StandardRole.TECHNOLOGIST, StandardRole.SIGNATORY, StandardRole.QUALITY_MANAGER, StandardRole.LAB_ADMIN)
        val signatory = setOf(StandardRole.SIGNATORY)
        val care = setOf(Purpose.CARE)
        val quality = setOf(Purpose.QUALITY)
        return PermissionSet(
            "instruments",
            listOf(
                PermissionDefinition(InstrumentsPermissions.VIEW_ANALYZERS, quality, bench, support = true),
                PermissionDefinition(InstrumentsPermissions.MANAGE_ANALYZERS, quality, setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(InstrumentsPermissions.APPROVE_MAPPINGS, quality, signatory),
                PermissionDefinition(InstrumentsPermissions.APPROVE_INTERFACES, quality, signatory),
                PermissionDefinition(InstrumentsPermissions.VIEW_MESSAGES, care, bench, support = true),
                PermissionDefinition(
                    InstrumentsPermissions.RESOLVE_RESULTS,
                    care,
                    setOf(StandardRole.TECHNOLOGIST, StandardRole.SIGNATORY),
                ),
            ),
        )
    }

    /** What plans include of the instruments module (plan §5.3): analyzer interfaces, up to the plan's number. */
    @Bean
    fun instrumentsEntitlements(): EntitlementSet =
        EntitlementSet(
            "instruments",
            features = listOf(FeatureDefinition(InstrumentsFeatures.ANALYZERS, "Analyzer interfaces: host query and result import")),
            limits = listOf(LimitDefinition(InstrumentsLimits.ANALYZERS, "Analyzers that aren't retired")),
        )
}

/** The instruments module's features. Every LIS plan includes [ANALYZERS]; Comply doesn't (plan §5.3). */
internal object InstrumentsFeatures {
    const val ANALYZERS = "instruments.analyzers"
}

/** How many analyzers a plan includes (plan §5.3): Solo 1, Lab 5, Chain 15, Enterprise by contract. */
internal object InstrumentsLimits {
    const val ANALYZERS = "instruments.analyzer-interfaces"
}

internal object InstrumentsPermissions {
    const val VIEW_ANALYZERS = "instruments.analyzer.view"
    const val MANAGE_ANALYZERS = "instruments.analyzer.manage"
    const val APPROVE_MAPPINGS = "instruments.mapping.approve"
    const val APPROVE_INTERFACES = "instruments.interface.approve"
    const val VIEW_MESSAGES = "instruments.message.view"
    const val RESOLVE_RESULTS = "instruments.result.resolve"
}
