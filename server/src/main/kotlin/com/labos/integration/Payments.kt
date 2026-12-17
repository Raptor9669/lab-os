package com.labos.integration

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.Paise
import java.time.Instant
import java.util.UUID

/**
 * UPI payments of an exact amount through the lab's own payment gateway, which the patient pays by
 * scanning a QR (implementation guide §12.5, ADR-062). The money goes straight to the lab. When
 * the gateway confirms one was paid, `events` announces it with [com.labos.integration.events.PaymentConfirmed].
 */
interface Payments {
    /** The lab's connected gateway's payee, or null when it has none. */
    fun payee(): Payee?

    /**
     * Asks the lab's gateway for [order], in the caller's transaction, which must be open: the
     * request is idempotent at the gateway, keyed by the order's reference, so asking again for the
     * same reference returns the same request.
     *
     * @throws PaymentGatewayNotConnected when the lab has no gateway connected.
     */
    fun requestUpi(order: UpiOrder): UpiPaymentRequest

    /**
     * Cancels [id] at the gateway, so it takes no payment for it, if it is still open. A payment
     * the gateway took before it heard is still confirmed.
     */
    fun cancel(id: PaymentRequestId)
}

@JvmInline
value class PaymentRequestId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

/** Who the patient pays: the lab's UPI ID and the name their app shows. */
data class Payee(
    val vpa: String,
    val name: String,
)

data class UpiOrder(
    /** The caller's own, unique within the lab, such as `billing.upi_request/<ID>`. */
    val reference: String,
    val amount: Paise,
    /** What the patient's app shows the payment is for, such as the bill's number. */
    val note: String,
) {
    init {
        require(amount > Paise.ZERO) { "A UPI payment is for more than nothing" }
        require(reference.length in 1..MAX_REFERENCE) { "An order's reference is 1 to $MAX_REFERENCE characters" }
        require(note.length in 1..MAX_NOTE) { "An order's note is 1 to $MAX_NOTE characters" }
    }

    private companion object {
        const val MAX_REFERENCE = 200
        const val MAX_NOTE = 50
    }
}

data class UpiPaymentRequest(
    val id: PaymentRequestId,
    /** The `upi://pay` link the QR carries, for the exact amount. */
    val upiUri: String,
    val payee: Payee,
    val expiresAt: Instant,
)

/** The lab has no payment gateway connected, so no QR can be made for it (ADR-062). */
class PaymentGatewayNotConnected :
    BusinessRuleViolation("INTEGRATION_PAYMENT_GATEWAY_NOT_CONNECTED", "The lab has no payment gateway connected")
