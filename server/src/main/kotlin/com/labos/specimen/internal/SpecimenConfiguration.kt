package com.labos.specimen.internal

import com.labos.platform.EntitlementSet
import com.labos.platform.FeatureDefinition
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.StandardRole
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration(proxyBeanMethods = false)
internal class SpecimenConfiguration {
    /**
     * Who works on samples (implementation guide §8.4, ADR-041). The desk and the phlebotomist make
     * labels and record collection; the bench records receipt and acceptance; the lab admin does
     * all of it. Every care role but accounts sees samples.
     */
    @Bean
    fun specimenPermissions(): PermissionSet {
        val collectors = setOf(StandardRole.FRONT_DESK, StandardRole.PHLEBOTOMIST, StandardRole.LAB_ADMIN)
        val bench = setOf(StandardRole.TECHNOLOGIST, StandardRole.SIGNATORY, StandardRole.LAB_ADMIN)
        val viewers = collectors + bench + StandardRole.QUALITY_MANAGER
        val care = setOf(Purpose.CARE)
        return PermissionSet(
            "specimen",
            listOf(
                PermissionDefinition(SpecimenPermissions.VIEW_SAMPLES, care, viewers),
                PermissionDefinition(SpecimenPermissions.MAKE_LABELS, care, collectors),
                PermissionDefinition(SpecimenPermissions.COLLECT, care, collectors),
                PermissionDefinition(SpecimenPermissions.RECEIVE, care, bench),
                PermissionDefinition(SpecimenPermissions.ACCEPT, care, bench),
            ),
        )
    }

    /** What plans include of the specimen module (plan §5.3): samples are part of the LIS. */
    @Bean
    fun specimenEntitlements(): EntitlementSet =
        EntitlementSet(
            "specimen",
            features = listOf(FeatureDefinition(SpecimenFeatures.SAMPLES, "Sample IDs, labels, collection, receipt and acceptance")),
        )
}

/** The specimen module's features. Every LIS plan includes [SAMPLES]; Comply doesn't (plan §5.3). */
internal object SpecimenFeatures {
    const val SAMPLES = "specimen.samples"
}

internal object SpecimenPermissions {
    const val VIEW_SAMPLES = "specimen.sample.view"
    const val MAKE_LABELS = "specimen.label.create"
    const val COLLECT = "specimen.sample.collect"
    const val RECEIVE = "specimen.sample.receive"
    const val ACCEPT = "specimen.sample.accept"
}
