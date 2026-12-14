package com.labos.saas.internal

import com.labos.platform.EntitlementSet
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.saas.internal.catalogue.PlanCatalogueFile
import com.labos.saas.internal.domain.DeclaredEntitlements
import com.labos.saas.internal.domain.PlanCatalogue
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.io.ClassPathResource

@Configuration(proxyBeanMethods = false)
internal class SaasConfiguration {
    /** Every module's features and limits. */
    @Bean
    fun declaredEntitlements(sets: List<EntitlementSet>): DeclaredEntitlements = DeclaredEntitlements(sets)

    /** The plans, from the versioned file every cell takes (plan §6.7). A mistake in it stops the server. */
    @Bean
    fun planCatalogue(declared: DeclaredEntitlements): PlanCatalogue =
        PlanCatalogue(PlanCatalogueFile.read(ClassPathResource(CATALOGUE)), declared)

    /**
     * What our own team does in the ops console (ADR-035): operators hold these, and no lab role
     * does. They read who each lab is and its plan, never its data, to support it.
     */
    @Bean
    fun saasPermissions(): PermissionSet =
        PermissionSet(
            "saas",
            listOf(SaasPermissions.VIEW_LABS, SaasPermissions.SET_UP_LAB, SaasPermissions.CHANGE_PLAN).map {
                PermissionDefinition(it, setOf(Purpose.SUPPORT), roles = emptySet(), operators = true)
            },
        )

    private companion object {
        const val CATALOGUE = "saas/plans.yaml"
    }
}

internal object SaasPermissions {
    const val VIEW_LABS = "saas.lab.view"
    const val SET_UP_LAB = "saas.lab.set-up"
    const val CHANGE_PLAN = "saas.plan.change"
}
