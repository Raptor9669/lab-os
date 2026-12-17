package com.labos.integration.internal.app

import com.labos.integration.Payee
import com.labos.integration.PaymentGatewayNotConnected
import com.labos.integration.PaymentRequestId
import com.labos.integration.Payments
import com.labos.integration.UpiOrder
import com.labos.integration.UpiPaymentRequest
import com.labos.integration.internal.adapters.GatewayOrder
import com.labos.integration.internal.db.PaymentAccountRepository
import com.labos.integration.internal.db.PaymentRequestRepository
import com.labos.integration.internal.domain.PaymentRequestStatus
import com.labos.integration.internal.domain.StoredPaymentRequest
import com.labos.platform.Ids
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * UPI payments through the lab's connected gateway (REQ-INTG-003, ADR-062). Each is a step of the
 * caller's use case, which checks the permission and records the audit event for what it does.
 * Asking the gateway is the one outbound call allowed in a user's transaction, being idempotent
 * (guide §22.5).
 */
@Service
internal class UpiPayments(
    private val accounts: PaymentAccountRepository,
    private val requests: PaymentRequestRepository,
    private val gateways: GatewayAccounts,
    private val properties: PaymentsProperties,
    private val clock: Clock,
) : Payments {
    @Transactional(readOnly = true)
    override fun payee(): Payee? = accounts.connected()?.payee

    @Transactional(propagation = Propagation.MANDATORY)
    override fun requestUpi(order: UpiOrder): UpiPaymentRequest {
        requests.withReference(order.reference)?.let { existing ->
            val account = checkNotNull(accounts.find(existing.accountId))
            require(existing.amount == order.amount) { "Reference ${order.reference} was asked for another amount" }
            return UpiPaymentRequest(existing.id, existing.upiUri, account.payee, existing.expiresAt)
        }
        val account = accounts.connected() ?: throw PaymentGatewayNotConnected()
        val id = PaymentRequestId(Ids.new())
        val now = clock.nowMicros()
        val expiresAt = now.plus(properties.requestLifetime)
        val created =
            gateways
                .adapterFor(account.provider)
                .createUpiOrder(gateways.credentialsOf(account), GatewayOrder(id.toString(), order.amount, order.note, expiresAt))
        requests.insert(
            StoredPaymentRequest(
                id = id,
                accountId = account.id,
                reference = order.reference,
                amount = order.amount,
                gatewayOrderId = created.orderId,
                upiUri = created.upiUri,
                requestedAt = now,
                expiresAt = expiresAt,
                status = PaymentRequestStatus.OPEN,
            ),
        )
        return UpiPaymentRequest(id, created.upiUri, account.payee, expiresAt)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun cancel(id: PaymentRequestId) {
        val request = requests.lock(id) ?: return
        if (request.status != PaymentRequestStatus.OPEN) return
        val account = checkNotNull(accounts.find(request.accountId))
        gateways.adapterFor(account.provider).cancel(gateways.credentialsOf(account), request.gatewayOrderId)
        requests.markCancelled(id, clock.nowMicros())
    }
}
