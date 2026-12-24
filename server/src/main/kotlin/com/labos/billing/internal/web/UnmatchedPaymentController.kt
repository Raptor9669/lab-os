package com.labos.billing.internal.web

import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.app.UnmatchedPaymentDetails
import com.labos.billing.internal.app.UnmatchedPayments
import com.labos.billing.internal.web.api.UnmatchedPaymentsApi
import com.labos.billing.internal.web.api.model.GatewayRefund
import com.labos.billing.internal.web.api.model.RefundOf
import com.labos.billing.internal.web.api.model.UnmatchedPaymentList
import com.labos.billing.internal.web.api.model.UnmatchedReason
import com.labos.platform.ETags
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.atUtc
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.billing.internal.web.api.model.BillPatient as BillPatientView
import com.labos.billing.internal.web.api.model.BillSite as BillSiteView
import com.labos.billing.internal.web.api.model.UnmatchedPayment as UnmatchedPaymentView

/** Gateway payments no bill could take (contract: contracts/openapi/billing/billing.yaml, ADR-062). */
@RestController
internal class UnmatchedPaymentController(
    private val unmatched: UnmatchedPayments,
) : UnmatchedPaymentsApi {
    @Requires(BillingPermissions.APPROVE_REFUNDS, Purpose.BILLING)
    override fun listUnmatchedPayments(): ResponseEntity<UnmatchedPaymentList> =
        ResponseEntity.ok(UnmatchedPaymentList(unmatched.waiting().map { it.toView() }))

    @Requires(BillingPermissions.APPROVE_REFUNDS, Purpose.BILLING)
    override fun recordGatewayRefund(
        unmatchedPaymentId: UUID,
        ifMatch: String,
        gatewayRefund: GatewayRefund,
    ): ResponseEntity<UnmatchedPaymentView> {
        val refunded = unmatched.refunded(unmatchedPaymentId, ETags.expectedVersion(ifMatch), gatewayRefund.refundReference)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, ETags.of(refunded.payment.version)).body(refunded.toView())
    }
}

private fun UnmatchedPaymentDetails.toView(): UnmatchedPaymentView =
    UnmatchedPaymentView(
        id = payment.id,
        bill = RefundOf(id = payment.billId.value, number = bill.number),
        site = BillSiteView(id = site.id.value, code = site.code, name = site.name),
        patient = BillPatientView(id = bill.patientId.value, number = bill.patientNumber, fullName = bill.patientName),
        amountPaise = payment.amount.value,
        upiReference = payment.upiReference,
        paidAt = payment.paidAt.atUtc(),
        reason = UnmatchedReason.forValue(payment.reason.code),
        refundReference = payment.refund?.reference,
        refundedAt = payment.refund?.recordedAt?.atUtc(),
        version = payment.version,
    )
