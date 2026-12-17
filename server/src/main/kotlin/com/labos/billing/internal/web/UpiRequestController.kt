package com.labos.billing.internal.web

import com.labos.billing.BillId
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.app.UpiRequests
import com.labos.billing.internal.web.api.UpiRequestsApi
import com.labos.billing.internal.web.api.model.NewUpiRequest
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Paise
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.execute
import com.labos.platform.nowMicros
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.util.UUID
import com.labos.billing.internal.web.api.model.UpiRequest as UpiRequestView

/** A bill's UPI QRs through the lab's own gateway (contract: contracts/openapi/billing/billing.yaml, ADR-062). */
@RestController
internal class UpiRequestController(
    private val upis: UpiRequests,
    private val idempotency: Idempotency,
    private val clock: Clock,
) : UpiRequestsApi {
    @Requires(BillingPermissions.TAKE_PAYMENTS, Purpose.BILLING)
    override fun createUpiRequest(
        billId: UUID,
        idempotencyKey: UUID,
        newUpiRequest: NewUpiRequest,
    ): ResponseEntity<UpiRequestView> =
        idempotency
            // The key covers the bill as well as the body, so a key used on one bill can't make another's QR.
            .execute(idempotencyKey, CREATE_UPI_REQUEST, mapOf("billId" to billId, "request" to newUpiRequest)) {
                IdempotentResponse.created(upis.make(BillId(billId), Paise(newUpiRequest.amountPaise)).toView(clock.nowMicros()))
            }.toResponseEntity()

    @Requires(BillingPermissions.TAKE_PAYMENTS, Purpose.BILLING)
    override fun getUpiRequest(
        billId: UUID,
        upiRequestId: UUID,
    ): ResponseEntity<UpiRequestView> = ResponseEntity.ok(upis.find(BillId(billId), upiRequestId).toView(clock.nowMicros()))

    @Requires(BillingPermissions.TAKE_PAYMENTS, Purpose.BILLING)
    override fun cancelUpiRequest(
        billId: UUID,
        upiRequestId: UUID,
    ): ResponseEntity<UpiRequestView> = ResponseEntity.ok(upis.cancel(BillId(billId), upiRequestId).toView(clock.nowMicros()))

    private companion object {
        const val CREATE_UPI_REQUEST = "billing.upi-request.create"
    }
}
