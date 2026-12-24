package com.labos.billing.internal.web

import com.labos.billing.AdvanceId
import com.labos.billing.BillId
import com.labos.billing.PaymentId
import com.labos.billing.RefundId
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.app.FindRefunds
import com.labos.billing.internal.app.RefundDetails
import com.labos.billing.internal.app.Refunds
import com.labos.billing.internal.domain.InvalidRefund
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.billing.internal.domain.Refund
import com.labos.billing.internal.domain.RefundForm
import com.labos.billing.internal.domain.RefundKind
import com.labos.billing.internal.web.api.RefundsApi
import com.labos.billing.internal.web.api.model.NewRefund
import com.labos.billing.internal.web.api.model.RefundList
import com.labos.billing.internal.web.api.model.RefundOf
import com.labos.billing.internal.web.api.model.RefundRefusal
import com.labos.platform.ETags
import com.labos.platform.FieldError
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Paise
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.atUtc
import com.labos.platform.execute
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.billing.internal.web.api.model.BillPatient as BillPatientView
import com.labos.billing.internal.web.api.model.BillSite as BillSiteView
import com.labos.billing.internal.web.api.model.PaymentMethod as PaymentMethodView
import com.labos.billing.internal.web.api.model.Refund as RefundView
import com.labos.billing.internal.web.api.model.RefundKind as RefundKindView
import com.labos.billing.internal.web.api.model.RefundStatus as RefundStatusView

/** Refunds and cancellations of bills (contract: contracts/openapi/billing/billing.yaml, ADR-055). */
@RestController
internal class RefundController(
    private val refunds: Refunds,
    private val findRefunds: FindRefunds,
    private val idempotency: Idempotency,
) : RefundsApi {
    @Requires(BillingPermissions.VIEW_BILLS, Purpose.BILLING)
    override fun listRefunds(
        billId: UUID?,
        advanceId: UUID?,
    ): ResponseEntity<RefundList> {
        val list =
            when {
                billId != null && advanceId == null -> findRefunds.ofBill(BillId(billId))
                advanceId != null && billId == null -> findRefunds.ofAdvance(AdvanceId(advanceId))
                billId == null -> throw InvalidRefund(listOf(FieldError("billId", "Required")))
                else -> throw InvalidRefund(listOf(FieldError("advanceId", "NotAllowed")))
            }
        return ResponseEntity.ok(RefundList(list.map { it.toView() }))
    }

    @Requires(BillingPermissions.REQUEST_REFUNDS, Purpose.BILLING)
    override fun createRefund(
        idempotencyKey: UUID,
        newRefund: NewRefund,
    ): ResponseEntity<RefundView> =
        idempotency
            .execute(idempotencyKey, CREATE_REFUND, newRefund) {
                val form =
                    RefundForm(
                        billId = newRefund.billId?.let(::BillId),
                        advanceId = newRefund.advanceId?.let(::AdvanceId),
                        kind = newRefund.kind?.let { RefundKind.fromCode(it.value) } ?: RefundKind.REFUND,
                        amount = newRefund.amountPaise?.let(::Paise),
                        method = newRefund.method?.let { PaymentMethod.fromCode(it.value) },
                        reason = newRefund.reason,
                        paymentId = newRefund.paymentId?.let(::PaymentId),
                    )
                IdempotentResponse.created(view(refunds.request(form)))
            }.toResponseEntity { refund -> header(HttpHeaders.ETAG, ETags.of(refund.version)) }

    @Requires(BillingPermissions.APPROVE_REFUNDS, Purpose.BILLING)
    override fun listPendingRefunds(): ResponseEntity<RefundList> = ResponseEntity.ok(RefundList(findRefunds.pending().map { it.toView() }))

    @Requires(BillingPermissions.VIEW_BILLS, Purpose.BILLING)
    override fun getRefund(refundId: UUID): ResponseEntity<RefundView> {
        val details = findRefunds.get(RefundId(refundId))
        return ResponseEntity.ok().header(HttpHeaders.ETAG, ETags.of(details.refund.version)).body(details.toView())
    }

    @Requires(BillingPermissions.APPROVE_REFUNDS, Purpose.BILLING)
    override fun approveRefund(
        refundId: UUID,
        ifMatch: String,
        handedBackByMe: Boolean?,
    ): ResponseEntity<RefundView> = respond(refunds.approve(RefundId(refundId), ETags.expectedVersion(ifMatch), handedBackByMe == true))

    @Requires(BillingPermissions.APPROVE_REFUNDS, Purpose.BILLING)
    override fun refuseRefund(
        refundId: UUID,
        ifMatch: String,
        refundRefusal: RefundRefusal,
    ): ResponseEntity<RefundView> = respond(refunds.refuse(RefundId(refundId), ETags.expectedVersion(ifMatch), refundRefusal.note))

    @Requires(BillingPermissions.REQUEST_REFUNDS, Purpose.BILLING)
    override fun withdrawRefund(
        refundId: UUID,
        ifMatch: String,
    ): ResponseEntity<RefundView> = respond(refunds.withdraw(RefundId(refundId), ETags.expectedVersion(ifMatch)))

    private fun view(refund: Refund): RefundView = findRefunds.details(listOf(refund)).single().toView()

    private fun respond(refund: Refund): ResponseEntity<RefundView> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, ETags.of(refund.version)).body(view(refund))

    private companion object {
        const val CREATE_REFUND = "billing.refund.create"
    }
}

private fun RefundDetails.toView(): RefundView =
    RefundView(
        id = refund.id.value,
        number = refund.number,
        supplier = supplier.toView(),
        site = BillSiteView(id = site.id.value, code = site.code, name = site.name),
        patient = BillPatientView(id = refund.patientId.value, number = voucher.patientNumber, fullName = voucher.patientName),
        bill = refund.billId?.let { RefundOf(id = it.value, number = voucher.number) },
        advance = refund.advanceId?.let { RefundOf(id = it.value, number = voucher.number) },
        kind = RefundKindView.forValue(refund.kind.code),
        tests = tests.takeIf { refund.kind.cancelsBill },
        movedTo = movedTo?.let { RefundOf(id = it.id.value, number = it.number) },
        method = refund.method?.let { PaymentMethodView.forValue(it.code) },
        amountPaise = refund.amount.value,
        reason = refund.reason,
        status = RefundStatusView.forValue(refund.status.code),
        requestedAt = refund.requestedAt.atUtc(),
        requestedBy = staffNames[refund.requestedBy],
        decidedAt = refund.decidedAt?.atUtc(),
        decidedBy = refund.decidedBy?.let(staffNames::get),
        note = refund.note,
        approvable = approvable,
        version = refund.version,
    )
