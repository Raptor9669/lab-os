package com.labos.integration.internal.app

import com.labos.integration.events.PaymentConfirmed
import com.labos.integration.internal.adapters.GatewayEvent
import com.labos.integration.internal.db.PaymentAccountRepository
import com.labos.integration.internal.db.PaymentRequestRepository
import com.labos.integration.internal.db.WebhookInboxRepository
import com.labos.integration.internal.domain.PaymentAccount
import com.labos.integration.internal.domain.PaymentRequestStatus
import com.labos.integration.internal.domain.StoredPaymentRequest
import com.labos.integration.internal.domain.WebhookOutcome
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.Locale
import java.util.UUID

/**
 * Gateways' webhooks (REQ-INTG-003, ADR-062): verified by the account's adapter before anything in
 * them is read, and processed at most once per event, however often they arrive. A payment for one
 * of the account's requests marks it paid and announces it, in the same transaction.
 */
@Service
internal class PaymentWebhooks(
    private val accounts: PaymentAccountRepository,
    private val requests: PaymentRequestRepository,
    private val inbox: WebhookInboxRepository,
    private val gateways: GatewayAccounts,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** What [body] for account [accountId] came to: null when the same event came before. */
    @Transactional
    fun receive(
        accountId: UUID,
        body: ByteArray,
        headers: (String) -> String?,
    ): WebhookOutcome? {
        val account = accounts.find(accountId) ?: throw ResourceNotFound("integration.payment-account")
        val adapter = gateways.adapterFor(account.provider)
        if (!adapter.verify(gateways.credentialsOf(account), body, headers)) {
            log.warn("A webhook for payment account {} isn't signed by its gateway", account.id)
            throw WebhookSignatureInvalid()
        }
        val event = adapter.eventOf(body) ?: throw WebhookInvalid()
        if (event.eventId.length > MAX_EVENT_ID) throw WebhookInvalid(listOf(FieldError("eventId", "Size")))
        if (!inbox.claim(account.id, event.eventId, clock.nowMicros())) return null
        val outcome = if (event is GatewayEvent.Paid) paid(account, event) else WebhookOutcome.IGNORED
        inbox.record(account.id, event.eventId, outcome)
        return outcome
    }

    private fun paid(
        account: PaymentAccount,
        event: GatewayEvent.Paid,
    ): WebhookOutcome {
        val upiReference = event.upiReference.trim().uppercase(Locale.ROOT)
        if (!UPI_REFERENCE.matches(upiReference)) throw WebhookInvalid(listOf(FieldError("utr", "Format")))
        val request = requests.lockOrder(account.id, event.orderId)
        return when {
            request == null -> WebhookOutcome.UNKNOWN_ORDER
            request.status == PaymentRequestStatus.PAID -> WebhookOutcome.IGNORED
            event.amount != request.amount -> mismatched(request, event)
            else -> confirmed(request, event, upiReference)
        }
    }

    /** Keeps a payment whose amount isn't its request's for someone to look into; it confirms nothing. */
    private fun mismatched(
        request: StoredPaymentRequest,
        event: GatewayEvent.Paid,
    ): WebhookOutcome {
        log.warn("Gateway payment for request {} isn't its amount", request.id)
        auditLog.record(
            AuditEntry(
                "integration.payment.mismatched",
                "integration.payment-request",
                request.id.value,
                Purpose.BILLING,
                detail = mapOf("amountPaise" to request.amount.value, "paidPaise" to event.amount.value),
            ),
        )
        return WebhookOutcome.MISMATCHED
    }

    /** Marks [request] paid and announces it, in the webhook's transaction. */
    private fun confirmed(
        request: StoredPaymentRequest,
        event: GatewayEvent.Paid,
        upiReference: String,
    ): WebhookOutcome {
        requests.markPaid(request.id, upiReference, event.paidAt)
        auditLog.record(
            AuditEntry(
                "integration.payment.confirmed",
                "integration.payment-request",
                request.id.value,
                Purpose.BILLING,
                detail =
                    mapOf(
                        "amountPaise" to request.amount.value,
                        "afterCancelling" to (request.status == PaymentRequestStatus.CANCELLED),
                    ),
            ),
        )
        events.publishEvent(
            PaymentConfirmed(
                eventId = Ids.new(),
                tenantId = TenantContext.current(),
                occurredAt = clock.nowMicros(),
                paymentRequestId = request.id,
                reference = request.reference,
                amount = request.amount,
                upiReference = upiReference,
                paidAt = event.paidAt,
            ),
        )
        return WebhookOutcome.CONFIRMED
    }

    private companion object {
        val log = LoggerFactory.getLogger(PaymentWebhooks::class.java)
        const val MAX_EVENT_ID = 200

        /** The UPI reference (UTR) as billing records it (ADR-040). */
        val UPI_REFERENCE = Regex("^[A-Z0-9]{6,35}$")
    }
}
