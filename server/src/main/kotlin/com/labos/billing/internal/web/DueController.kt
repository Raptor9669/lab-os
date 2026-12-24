package com.labos.billing.internal.web

import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.app.FindDues
import com.labos.billing.internal.web.api.DuesApi
import com.labos.billing.internal.web.api.model.Due
import com.labos.billing.internal.web.api.model.DueList
import com.labos.identity.PatientId
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SiteId
import com.labos.platform.atUtc
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.billing.internal.web.api.model.BillPatient as BillPatientView
import com.labos.billing.internal.web.api.model.BillSite as BillSiteView

/** The bills due (contract: contracts/openapi/billing/billing.yaml, ADR-054). */
@RestController
internal class DueController(
    private val findDues: FindDues,
) : DuesApi {
    @Requires(BillingPermissions.VIEW_BILLS, Purpose.BILLING)
    override fun listDues(
        siteId: UUID?,
        patientId: UUID?,
        rateCard: String?,
        number: String?,
    ): ResponseEntity<DueList> {
        val dues = findDues.list(siteId?.let(::SiteId), patientId?.let(::PatientId), rateCard, number)
        return ResponseEntity.ok(
            DueList(
                items =
                    dues.bills.map { bill ->
                        val site = dues.sites.getValue(bill.siteId)
                        Due(
                            billId = bill.billId.value,
                            number = bill.number,
                            issuedAt = bill.issuedAt.atUtc(),
                            site = BillSiteView(id = site.id.value, code = site.code, name = site.name),
                            patient = BillPatientView(id = bill.patientId.value, number = bill.patientNumber, fullName = bill.patientName),
                            totalPaise = bill.total.value,
                            paidPaise = (bill.total - bill.due).value,
                            duePaise = bill.due.value,
                            rateCard = bill.rateCardName,
                        )
                    },
                count = dues.summary.count,
                totalDuePaise = dues.summary.total.value,
            ),
        )
    }
}
