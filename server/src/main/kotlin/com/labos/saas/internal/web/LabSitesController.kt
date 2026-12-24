package com.labos.saas.internal.web

import com.labos.platform.ETags
import com.labos.platform.IdempotentResponse
import com.labos.platform.ManagedSite
import com.labos.platform.NewSite
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SiteChange
import com.labos.platform.SiteId
import com.labos.platform.TenantId
import com.labos.saas.internal.SaasPermissions
import com.labos.saas.internal.app.SiteOperations
import com.labos.saas.internal.web.api.LabSitesApi
import com.labos.saas.internal.web.api.model.FirstSite
import com.labos.saas.internal.web.api.model.LabSite
import com.labos.saas.internal.web.api.model.LabSiteList
import com.labos.saas.internal.web.api.model.LabSiteStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.saas.internal.web.api.model.SiteChange as SiteChangeView

/** A lab's sites, for our own team in the ops console (contract: contracts/openapi/saas/saas.yaml, ADR-146). */
@RestController
internal class LabSitesController(
    private val sites: SiteOperations,
) : LabSitesApi {
    @Requires(SaasPermissions.VIEW_LABS, Purpose.SUPPORT)
    override fun listLabSites(labId: UUID): ResponseEntity<LabSiteList> =
        ResponseEntity.ok(LabSiteList(items = sites.all(TenantId(labId)).map { it.toView() }))

    @Requires(SaasPermissions.MANAGE_SITES, Purpose.SUPPORT)
    override fun addLabSite(
        labId: UUID,
        idempotencyKey: UUID,
        firstSite: FirstSite,
    ): ResponseEntity<LabSite> {
        val site = firstSite.let { NewSite(it.code, it.name.trim(), it.stateCode, it.pincode) }
        val added = sites.add(idempotencyKey, TenantId(labId), site)
        return IdempotentResponse(added.status, added.body.toView(), added.replayed).toResponseEntity()
    }

    @Requires(SaasPermissions.MANAGE_SITES, Purpose.SUPPORT)
    override fun changeLabSite(
        labId: UUID,
        siteId: UUID,
        ifMatch: String,
        siteChange: SiteChangeView,
    ): ResponseEntity<LabSite> {
        val change = siteChange.let { SiteChange(it.name.trim(), it.stateCode, it.pincode, it.status == LabSiteStatus.ACTIVE) }
        return ResponseEntity.ok(sites.change(TenantId(labId), SiteId(siteId), change, ETags.expectedVersion(ifMatch)).toView())
    }

    private fun ManagedSite.toView() =
        LabSite(
            id = id.value,
            code = code,
            name = name,
            stateCode = stateCode,
            pincode = pincode,
            status = if (open) LabSiteStatus.ACTIVE else LabSiteStatus.CLOSED,
            rules = rules,
            version = version,
        )
}
