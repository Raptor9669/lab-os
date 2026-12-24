package com.labos.platform.internal.web

import com.labos.platform.ETags
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SiteId
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.internal.app.LabSite
import com.labos.platform.internal.app.LabSites
import com.labos.platform.internal.app.SiteDetailsForm
import com.labos.platform.internal.web.api.SitesApi
import com.labos.platform.internal.web.api.model.EstablishmentRegistration
import com.labos.platform.internal.web.api.model.Site
import com.labos.platform.internal.web.api.model.SiteDetails
import com.labos.platform.internal.web.api.model.SiteList
import com.labos.platform.internal.web.api.model.SiteRules
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.platform.internal.web.api.model.SiteDetailsForm as SiteDetailsFormView

/** The lab's sites, and the details their documents print (contract: contracts/openapi/platform/platform.yaml). */
@RestController
internal class SitesController(
    private val sites: LabSites,
) : SitesApi {
    @Requires(PlatformPermissions.VIEW_SITES, Purpose.STATUTORY)
    override fun listSites(): ResponseEntity<SiteList> =
        ResponseEntity.ok(
            SiteList(
                items =
                    sites.all(Purpose.STATUTORY).map {
                        Site(
                            id = it.id.value,
                            code = it.code,
                            name = it.name,
                            stateCode = it.stateCode,
                            pincode = it.pincode,
                            status = status(it),
                        )
                    },
            ),
        )

    @Requires(PlatformPermissions.VIEW_SITES, Purpose.STATUTORY)
    override fun getSite(siteId: UUID): ResponseEntity<SiteDetails> = respond(sites.find(SiteId(siteId), Purpose.STATUTORY))

    @Requires(PlatformPermissions.MANAGE_SITES, Purpose.STATUTORY)
    override fun changeSiteDetails(
        siteId: UUID,
        ifMatch: String,
        siteDetailsForm: SiteDetailsFormView,
    ): ResponseEntity<SiteDetails> =
        respond(
            sites.changeDetails(
                SiteId(siteId),
                SiteDetailsForm(siteDetailsForm.address, siteDetailsForm.registrationNumber, siteDetailsForm.gstin),
                ETags.expectedVersion(ifMatch),
            ),
        )

    private fun respond(site: LabSite): ResponseEntity<SiteDetails> = ResponseEntity.ok().eTag(ETags.of(site.version)).body(site.toView())

    private fun LabSite.toView(): SiteDetails =
        SiteDetails(
            id = id.value,
            code = code,
            name = name,
            stateCode = stateCode,
            pincode = pincode,
            status = SiteDetails.Status.forValue(status(this).value),
            address = address,
            registrationNumber = registrationNumber,
            gstin = gstin,
            rules =
                SiteRules(
                    id = rules.id,
                    version = rules.version,
                    name = rules.name,
                    establishmentRegistration =
                        rules.establishmentRegistration?.let { registration ->
                            EstablishmentRegistration(
                                law = registration.law,
                                label = registration.label,
                                showOn =
                                    registration.showOn.sortedBy {
                                        it.ordinal
                                    }.map { EstablishmentRegistration.ShowOn.forValue(it.code) },
                            )
                        },
                ),
            version = version,
        )

    private fun status(site: LabSite): Site.Status = if (site.open) Site.Status.ACTIVE else Site.Status.CLOSED
}
