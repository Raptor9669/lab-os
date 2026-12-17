package com.labos.integration.internal.domain

import com.labos.integration.Payee
import com.labos.integration.PaymentRequestId
import com.labos.platform.Paise
import com.labos.platform.UserId
import java.time.Instant
import java.util.UUID

/** A payment gateway Lab OS has an adapter for (ADR-062). Real gateways come once the pilot chooses one. */
internal enum class PaymentProvider(
    val code: String,
) {
    /** Takes no money: stands in for a gateway in development and tests, and signs its webhooks as one would. */
    SIMULATOR("simulator"),
    ;

    companion object {
        fun fromCode(code: String): PaymentProvider = entries.first { it.code == code }
    }
}

/** A lab's payment-gateway account; its secrets stay sealed with the lab's keyset (ADR-061). */
internal class PaymentAccount(
    val id: UUID,
    val provider: PaymentProvider,
    val payee: Payee,
    val sealedSecrets: ByteArray,
    val connectedAt: Instant,
    val connectedBy: UserId,
    val disconnectedAt: Instant?,
) {
    /** Where its sealed secrets are kept, which they are sealed for. */
    val secretsContext: String get() = "integration.payment_account/$id"
}

internal enum class PaymentRequestStatus(
    val code: String,
) {
    OPEN("open"),
    PAID("paid"),
    CANCELLED("cancelled"),
    ;

    companion object {
        fun fromCode(code: String): PaymentRequestStatus = entries.first { it.code == code }
    }
}

internal data class StoredPaymentRequest(
    val id: PaymentRequestId,
    val accountId: UUID,
    val reference: String,
    val amount: Paise,
    val gatewayOrderId: String,
    val upiUri: String,
    val requestedAt: Instant,
    val expiresAt: Instant,
    val status: PaymentRequestStatus,
)

/** What became of a webhook event, kept once per event so a repeat is ignored (ADR-062). */
internal enum class WebhookOutcome(
    val code: String,
) {
    /** It confirmed an open or cancelled request was paid. */
    CONFIRMED("confirmed"),

    /** Nothing to do: not a payment, or one already confirmed. */
    IGNORED("ignored"),

    /** It names no request made under the account. */
    UNKNOWN_ORDER("unknown-order"),

    /** Its amount isn't the request's: kept for someone to look into, never confirmed. */
    MISMATCHED("mismatched"),
}
