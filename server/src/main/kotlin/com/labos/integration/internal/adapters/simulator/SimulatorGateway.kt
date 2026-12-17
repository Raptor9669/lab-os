package com.labos.integration.internal.adapters.simulator

import com.labos.integration.internal.adapters.CreatedOrder
import com.labos.integration.internal.adapters.GatewayCredentials
import com.labos.integration.internal.adapters.GatewayEvent
import com.labos.integration.internal.adapters.GatewayOrder
import com.labos.integration.internal.adapters.PaymentGatewayAdapter
import com.labos.integration.internal.adapters.UpiLinks
import com.labos.integration.internal.domain.PaymentProvider
import com.labos.platform.Paise
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * A gateway that takes no money, for development and tests (ADR-062). Its orders are named after
 * their receipts, so asking twice gives the same one, and its QR pays the lab's own UPI ID. It
 * signs a webhook as real gateways do: HMAC-SHA256 of the raw body under the account's webhook
 * secret, in `X-Simulator-Signature: sha256=<hex>`.
 */
internal class SimulatorGateway(
    private val mapper: JsonMapper,
) : PaymentGatewayAdapter {
    override val provider = PaymentProvider.SIMULATOR
    override val secretNames = setOf(WEBHOOK_SECRET)

    override fun createUpiOrder(
        account: GatewayCredentials,
        order: GatewayOrder,
    ): CreatedOrder {
        val orderId = "sim_" + order.receipt.replace("-", "")
        return CreatedOrder(orderId, UpiLinks.pay(account.payee, order.amount, orderId, order.note))
    }

    override fun cancel(
        account: GatewayCredentials,
        orderId: String,
    ) = Unit

    override fun verify(
        account: GatewayCredentials,
        body: ByteArray,
        headers: (String) -> String?,
    ): Boolean {
        val given = headers(SIGNATURE_HEADER)?.removePrefix(SIGNATURE_PREFIX) ?: return false
        val expected = signature(checkNotNull(account.secrets[WEBHOOK_SECRET]), body)
        return MessageDigest.isEqual(given.toByteArray(), expected.toByteArray())
    }

    override fun eventOf(body: ByteArray): GatewayEvent? {
        val event = runCatching { mapper.readValue(body, SimulatorEvent::class.java) }.getOrNull()
        val eventId = event?.eventId?.takeIf { it.isNotBlank() } ?: return null
        return if (event.status == PAID) event.paid(eventId) else GatewayEvent.Other(eventId)
    }

    /** The payment [this] event reports, or null when it leaves out any of it. */
    private fun SimulatorEvent.paid(eventId: String): GatewayEvent.Paid? {
        val amount = amountPaise?.let(::Paise)
        val paid = utr?.let { reference -> paidAt?.let { reference to it } }
        return if (orderId == null || amount == null ||
            paid == null
        ) {
            null
        } else {
            GatewayEvent.Paid(eventId, orderId, amount, paid.first, paid.second)
        }
    }

    /** The body a simulator webhook carries. */
    data class SimulatorEvent(
        val eventId: String? = null,
        val orderId: String? = null,
        val status: String? = null,
        val amountPaise: Long? = null,
        val utr: String? = null,
        val paidAt: Instant? = null,
    )

    companion object {
        const val WEBHOOK_SECRET = "webhookSecret"
        const val SIGNATURE_HEADER = "X-Simulator-Signature"
        private const val SIGNATURE_PREFIX = "sha256="
        private const val PAID = "paid"
        private const val HMAC = "HmacSHA256"

        /** How the simulator signs [body] under [secret]: what its `X-Simulator-Signature` carries after `sha256=`. */
        fun signature(
            secret: String,
            body: ByteArray,
        ): String {
            val mac = Mac.getInstance(HMAC).apply { init(SecretKeySpec(secret.toByteArray(), HMAC)) }
            return HexFormat.of().formatHex(mac.doFinal(body))
        }
    }
}
