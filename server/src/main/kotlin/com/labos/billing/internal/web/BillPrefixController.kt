package com.labos.billing.internal.web

import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.app.BillPrefixSettings
import com.labos.billing.internal.web.api.BillPrefixesApi
import com.labos.billing.internal.web.api.model.BillPrefix
import com.labos.billing.internal.web.api.model.BillPrefixList
import com.labos.billing.internal.web.api.model.NewBillPrefix
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SiteId
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** How each site's bill numbers start (contract: contracts/openapi/billing/billing.yaml, ADR-040). */
@RestController
internal class BillPrefixController(
    private val settings: BillPrefixSettings,
) : BillPrefixesApi {
    @Requires(BillingPermissions.MANAGE_PREFIXES, Purpose.BILLING)
    override fun listBillPrefixes(): ResponseEntity<BillPrefixList> = ResponseEntity.ok(BillPrefixList(settings.list().map { it.toView() }))

    @Requires(BillingPermissions.MANAGE_PREFIXES, Purpose.BILLING)
    override fun setBillPrefix(
        siteId: UUID,
        newBillPrefix: NewBillPrefix,
    ): ResponseEntity<BillPrefix> = ResponseEntity.ok(settings.set(SiteId(siteId), newBillPrefix.prefix).toView())
}
