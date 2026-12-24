package com.labos.identity.internal

import com.labos.identity.internal.app.IdentityProperties
import com.labos.identity.internal.domain.MatchScorer
import com.labos.platform.EntitlementSet
import com.labos.platform.FeatureDefinition
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.StandardRole
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration(proxyBeanMethods = false)
internal class IdentityConfiguration {
    /** Who may register and see patients (implementation guide §8.4). */
    @Bean
    fun identityPermissions(): PermissionSet =
        PermissionSet(
            "identity",
            listOf(
                PermissionDefinition(
                    IdentityPermissions.REGISTER,
                    setOf(Purpose.CARE),
                    setOf(StandardRole.FRONT_DESK, StandardRole.PHLEBOTOMIST, StandardRole.LAB_ADMIN),
                ),
                // Bringing in the lab's patients from its own LIS is the lab admin's (ADR-036).
                PermissionDefinition(IdentityPermissions.IMPORT, setOf(Purpose.CARE), setOf(StandardRole.LAB_ADMIN)),
                // The desk corrects a name, sex or birth date it took down wrong, with a reason (ADR-103).
                PermissionDefinition(
                    IdentityPermissions.CORRECT,
                    setOf(Purpose.CARE),
                    setOf(StandardRole.FRONT_DESK, StandardRole.LAB_ADMIN),
                ),
                // A supervisor merges duplicates after seeing both, and undoes merges (ADR-059).
                PermissionDefinition(IdentityPermissions.MERGE, setOf(Purpose.CARE), setOf(StandardRole.LAB_ADMIN)),
                // Whoever makes a visit names its referring doctor, at the desk or on a round (ADR-057, ADR-148).
                PermissionDefinition(
                    IdentityPermissions.REGISTER_PRACTITIONERS,
                    setOf(Purpose.CARE),
                    setOf(StandardRole.FRONT_DESK, StandardRole.PHLEBOTOMIST, StandardRole.LAB_ADMIN),
                ),
                PermissionDefinition(
                    IdentityPermissions.VIEW_PRACTITIONERS,
                    setOf(Purpose.CARE),
                    setOf(StandardRole.FRONT_DESK, StandardRole.PHLEBOTOMIST, StandardRole.LAB_ADMIN),
                    support = true,
                ),
                PermissionDefinition(
                    IdentityPermissions.VIEW,
                    setOf(Purpose.CARE, Purpose.BILLING, Purpose.QUALITY, Purpose.STATUTORY, Purpose.PATIENT_REQUEST),
                    StandardRole.entries.toSet(),
                    support = true,
                ),
            ),
        )

    /**
     * What plans include of the identity module (plan §5.3): the patient index is the LIS's front
     * desk. What the privacy kit needs of identity is in every plan, so it is no feature (ADR-036).
     */
    @Bean
    fun identityEntitlements(): EntitlementSet =
        EntitlementSet(
            "identity",
            features =
                listOf(
                    FeatureDefinition(
                        IdentityFeatures.PATIENTS,
                        "Registering patients without a lab reference, searching them and matching duplicates",
                    ),
                ),
        )

    @Bean
    fun matchScorer(properties: IdentityProperties): MatchScorer = MatchScorer(properties.matching)
}

/**
 * The identity module's features. Every LIS plan includes [PATIENTS]; Comply, which has only the
 * privacy kit, doesn't (plan §5.2, §5.3). Without it a lab still registers patients with the ID
 * its own LIS gave them, imports them, opens them and finds them by that ID (ADR-036).
 */
internal object IdentityFeatures {
    const val PATIENTS = "identity.patients"
}

internal object IdentityPermissions {
    const val REGISTER = "identity.patient.register"
    const val VIEW = "identity.patient.view"
    const val CORRECT = "identity.patient.correct"
    const val IMPORT = "identity.patient.import"
    const val MERGE = "identity.patient.merge"
    const val REGISTER_PRACTITIONERS = "identity.practitioner.register"
    const val VIEW_PRACTITIONERS = "identity.practitioner.view"
}
