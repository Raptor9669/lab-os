package com.labos.identity.internal

import com.labos.identity.internal.app.IdentityProperties
import com.labos.identity.internal.domain.MatchScorer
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
                PermissionDefinition(
                    IdentityPermissions.VIEW,
                    setOf(Purpose.CARE, Purpose.BILLING, Purpose.QUALITY, Purpose.STATUTORY, Purpose.PATIENT_REQUEST),
                    StandardRole.entries.toSet(),
                ),
            ),
        )

    @Bean
    fun matchScorer(properties: IdentityProperties): MatchScorer = MatchScorer(properties.matching)
}

internal object IdentityPermissions {
    const val REGISTER = "identity.patient.register"
    const val VIEW = "identity.patient.view"
}
