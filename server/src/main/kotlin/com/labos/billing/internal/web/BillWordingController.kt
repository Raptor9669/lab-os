package com.labos.billing.internal.web

import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.app.BillWordingSettings
import com.labos.billing.internal.app.SiteWording
import com.labos.billing.internal.domain.BillWording
import com.labos.billing.internal.web.api.BillWordingsApi
import com.labos.billing.internal.web.api.model.BillWordingList
import com.labos.billing.internal.web.api.model.NewBillWording
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SiteId
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.billing.internal.web.api.model.BillWording as BillWordingView

/** What each site's bills say besides (contract: contracts/openapi/billing/billing.yaml, ADR-135). */
@RestController
internal class BillWordingController(
    private val settings: BillWordingSettings,
) : BillWordingsApi {
    @Requires(BillingPermissions.MANAGE_WORDING, Purpose.BILLING)
    override fun listBillWordings(): ResponseEntity<BillWordingList> =
        ResponseEntity.ok(BillWordingList(settings.list().map { it.toView() }))

    @Requires(BillingPermissions.MANAGE_WORDING, Purpose.BILLING)
    override fun setBillWording(
        siteId: UUID,
        newBillWording: NewBillWording,
    ): ResponseEntity<BillWordingView> =
        ResponseEntity.ok(settings.set(SiteId(siteId), BillWording(newBillWording.sacCode, newBillWording.statement)).toView())
}

private fun SiteWording.toView(): BillWordingView =
    BillWordingView(
        siteId = site.id.value,
        siteCode = site.code,
        siteName = site.name,
        address = site.address,
        gstin = site.gstin,
        sacCode = wording.sacCode,
        statement = wording.statement,
    )
