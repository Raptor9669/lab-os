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
     * labels, record collection and send samples to the lab; the bench records receipt and acceptance; the lab admin does
     * all of it, and the bench stores and disposes of them (ADR-064). The lab admin adds the racks
     * and sets how long samples are kept. Every care role but accounts sees samples. The lab admin
     * reserves and prints downtime labels, and the desk and the lab admin back-enter the samples of
     * an outage (ADR-092).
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
                PermissionDefinition(SpecimenPermissions.VIEW_SAMPLES, care, viewers, support = true),
                PermissionDefinition(SpecimenPermissions.MAKE_LABELS, care, collectors),
                PermissionDefinition(SpecimenPermissions.COLLECT, care, collectors),
                PermissionDefinition(SpecimenPermissions.SEND, care, collectors),
                PermissionDefinition(SpecimenPermissions.RECEIVE, care, bench),
                PermissionDefinition(SpecimenPermissions.ACCEPT, care, bench),
                PermissionDefinition(SpecimenPermissions.ALIQUOT, care, bench),
                PermissionDefinition(SpecimenPermissions.STORE, care, bench),
                PermissionDefinition(SpecimenPermissions.DISPOSE, care, bench),
                PermissionDefinition(SpecimenPermissions.MANAGE_RACKS, care, setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(SpecimenPermissions.MANAGE_DOWNTIME, care, setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(SpecimenPermissions.BACK_ENTER, care, setOf(StandardRole.FRONT_DESK, StandardRole.LAB_ADMIN)),
            ),
        )
    }

    /** What plans include of the specimen module (plan §5.3): samples are part of the LIS. */
    @Bean
    fun specimenEntitlements(): EntitlementSet =
        EntitlementSet(
            "specimen",
            features =
                listOf(
                    FeatureDefinition(
                        SpecimenFeatures.SAMPLES,
                        "Sample IDs, labels, collection, sending, receipt, acceptance or rejection, aliquots, storage and disposal",
                    ),
                ),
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
    const val SEND = "specimen.sample.send"
    const val RECEIVE = "specimen.sample.receive"
    const val ACCEPT = "specimen.sample.accept"
    const val ALIQUOT = "specimen.sample.aliquot"
    const val STORE = "specimen.sample.store"
    const val DISPOSE = "specimen.sample.dispose"
    const val MANAGE_RACKS = "specimen.rack.manage"
    const val MANAGE_DOWNTIME = "specimen.downtime.manage"
    const val BACK_ENTER = "specimen.sample.back-enter"
}
