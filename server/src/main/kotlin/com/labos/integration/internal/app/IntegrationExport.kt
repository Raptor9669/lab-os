package com.labos.integration.internal.app

import com.labos.integration.Fhir
import com.labos.integration.FhirLocation
import com.labos.integration.FhirOrganization
import com.labos.platform.ExportArchive
import com.labos.platform.Sites
import com.labos.platform.TenantContext
import com.labos.platform.TenantExportPart
import com.labos.platform.Tenants
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.json.JsonMapper

/**
 * Integration's share of the tenant export (ADR-091): its tables, less the gateway's sealed
 * secrets; and the lab as a FHIR Organization, with its sites as Locations, which every other
 * module's resources sit within.
 */
internal class IntegrationExportPart(
    private val fhir: Fhir,
    private val tenants: Tenants,
    private val sites: Sites,
) : TenantExportPart(
        module = "integration",
        schema = "integration",
        excludedColumns = setOf("payment_account.sealed_secrets"),
    ) {
    override fun write(archive: ExportArchive) {
        val lab = checkNotNull(tenants.find(TenantContext.current())) { "The tenant exists" }
        archive.ndjson(
            "fhir/Organization.ndjson",
            sequenceOf(fhir.organization(FhirOrganization(lab.id.value, lab.slug, lab.legalName, lab.displayName))),
        )
        archive.ndjson(
            "fhir/Location.ndjson",
            sites.all().asSequence().map { site ->
                fhir.location(FhirLocation(site.id.value, lab.id.value, site.code, site.name, site.open, site.address))
            },
        )
    }
}

@Configuration(proxyBeanMethods = false)
internal class IntegrationExportConfiguration {
    /** The FHIR R4 mapping every module's export uses (guide §7.4). */
    @Bean
    fun fhir(mapper: JsonMapper): Fhir = Fhir(mapper)

    @Bean
    fun integrationExportPart(
        fhir: Fhir,
        tenants: Tenants,
        sites: Sites,
    ): TenantExportPart = IntegrationExportPart(fhir, tenants, sites)
}
