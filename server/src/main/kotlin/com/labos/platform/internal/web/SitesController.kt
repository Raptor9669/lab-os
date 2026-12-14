package com.labos.platform.internal.web

import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.internal.app.LabSites
import com.labos.platform.internal.web.api.SitesApi
import com.labos.platform.internal.web.api.model.Site
import com.labos.platform.internal.web.api.model.SiteList
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController

/** The lab's sites, for choosing where a role is held (contract: contracts/openapi/platform/platform.yaml). */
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
                            status = if (it.open) Site.Status.ACTIVE else Site.Status.CLOSED,
                        )
                    },
            ),
        )
}
