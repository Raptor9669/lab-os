package com.labos.integration.internal.adapters

import com.labos.integration.Payee
import com.labos.integration.internal.domain.PaymentProvider
import com.labos.platform.Paise
import java.time.Instant

/**
 * One payment gateway's API (ADR-062). The only code that knows a gateway's calls and webhook
 * format; everything else sees UPI requests and paid events.
 */
internal interface PaymentGatewayAdapter {
    val provider: PaymentProvider

    /** The names of the secrets an account with this gateway needs, such as its webhook secret. */
    val secretNames: Set<String>

    /** Asks the gateway for a UPI payment; asking again with the same [GatewayOrder.receipt] returns the same order. */
    fun createUpiOrder(
        account: GatewayCredentials,
        order: GatewayOrder,
    ): CreatedOrder

    /** Closes [orderId], so the gateway takes no more payments for it. */
    fun cancel(
        account: GatewayCredentials,
        orderId: String,
    )

    /** Whether [body], with the request's [headers], was signed by the gateway for [account]. */
    fun verify(
        account: GatewayCredentials,
        body: ByteArray,
        headers: (String) -> String?,
    ): Boolean

    /** The event a verified [body] carries, or null when it isn't one the adapter can read. */
    fun eventOf(body: ByteArray): GatewayEvent?
}

/** An account's payee and its opened secrets. Its string form leaves the secrets out. */
internal class GatewayCredentials(
    val payee: Payee,
    val secrets: Map<String, String>,
) {
    override fun toString(): String = "GatewayCredentials(payee=$payee)"
}

internal data class GatewayOrder(
    /** Ours, unique within the account: the payment request's ID. */
    val receipt: String,
    val amount: Paise,
    val note: String,
    val expiresAt: Instant,
)

internal data class CreatedOrder(
    val orderId: String,
    val upiUri: String,
)

/** What a gateway's webhook says happened. */
internal sealed interface GatewayEvent {
    /** The gateway's own ID for the event, the same on every retry. */
    val eventId: String

    data class Paid(
        override val eventId: String,
        val orderId: String,
        val amount: Paise,
        val upiReference: String,
        val paidAt: Instant,
    ) : GatewayEvent

    /** Any other event, which needs nothing done. */
    data class Other(
        override val eventId: String,
    ) : GatewayEvent
}
