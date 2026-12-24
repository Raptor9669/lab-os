package com.labos.billing.internal.web

import com.labos.billing.AdvanceId
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.app.AdvanceDetails
import com.labos.billing.internal.app.Advances
import com.labos.billing.internal.domain.AdvanceForm
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.billing.internal.web.api.AdvancesApi
import com.labos.billing.internal.web.api.model.AdvanceList
import com.labos.billing.internal.web.api.model.AdvanceMethod
import com.labos.billing.internal.web.api.model.NewAdvance
import com.labos.billing.internal.web.api.model.RefundOf
import com.labos.identity.PatientId
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Paise
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SiteId
import com.labos.platform.atUtc
import com.labos.platform.execute
import com.labos.platform.total
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.billing.internal.web.api.model.Advance as AdvanceView
import com.labos.billing.internal.web.api.model.BillPatient as BillPatientView
import com.labos.billing.internal.web.api.model.BillSite as BillSiteView

/** Patients' advances and their receipts (contract: contracts/openapi/billing/billing.yaml, ADR-054). */
@RestController
internal class AdvanceController(
    private val advances: Advances,
    private val idempotency: Idempotency,
) : AdvancesApi {
    @Requires(BillingPermissions.TAKE_PAYMENTS, Purpose.BILLING)
    override fun createAdvance(
        idempotencyKey: UUID,
        newAdvance: NewAdvance,
    ): ResponseEntity<AdvanceView> =
        idempotency
            .execute(idempotencyKey, CREATE_ADVANCE, newAdvance) {
                val form =
                    AdvanceForm(
                        patientId = PatientId(newAdvance.patientId),
                        siteId = SiteId(newAdvance.siteId),
                        method = PaymentMethod.fromCode(newAdvance.method.value),
                        amount = Paise(newAdvance.amountPaise),
                        reference = newAdvance.reference,
                    )
                IdempotentResponse.created(advances.take(form).toView())
            }.toResponseEntity()

    @Requires(BillingPermissions.VIEW_BILLS, Purpose.BILLING)
    override fun getAdvance(advanceId: UUID): ResponseEntity<AdvanceView> = ResponseEntity.ok(advances.get(AdvanceId(advanceId)).toView())

    @Requires(BillingPermissions.VIEW_BILLS, Purpose.BILLING)
    override fun listPatientAdvances(patientId: UUID): ResponseEntity<AdvanceList> {
        val list = advances.ofPatient(PatientId(patientId))
        return ResponseEntity.ok(AdvanceList(items = list.map { it.toView() }, leftPaise = list.map { it.left }.total().value))
    }

    private companion object {
        const val CREATE_ADVANCE = "billing.advance.create"
    }
}

private fun AdvanceDetails.toView(): AdvanceView =
    AdvanceView(
        id = advance.id.value,
        number = advance.number,
        receivedAt = advance.receivedAt.atUtc(),
        receivedBy = advance.receivedBy?.let(staffNames::get),
        supplier = supplier.toView(),
        site = BillSiteView(id = site.id.value, code = site.code, name = site.name),
        patient = BillPatientView(id = advance.patientId.value, number = advance.patientNumber, fullName = advance.patientName),
        method = AdvanceMethod.forValue(advance.method.code),
        fromBill = fromBill?.let { RefundOf(id = checkNotNull(it.id) { "A bill the lab made is kept" }.value, number = it.number) },
        amountPaise = advance.amount.value,
        reference = advance.reference,
        spentPaise = spent.value,
        refundedPaise = refunded.value,
        leftPaise = left.value,
    )
