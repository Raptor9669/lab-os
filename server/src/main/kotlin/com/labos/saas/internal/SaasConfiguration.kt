package com.labos.saas.internal

import com.labos.platform.EntitlementSet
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

    private companion object {
        const val CATALOGUE = "saas/plans.yaml"
    }
}
