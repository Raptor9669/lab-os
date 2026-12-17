package com.labos.integration.internal.web

import com.labos.integration.internal.app.PaymentWebhooks
import com.labos.platform.SignedWebhook
import com.labos.platform.TenantReference
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Where the lab's payment gateway sends its webhooks (REQ-INTG-003, ADR-062), outside the staff
 * API: the reference names the lab and its account, and the platform runs the request for that lab
 * as the system. 204 when taken, or when the same event came before, so the gateway stops retrying.
 */
@RestController
@RequestMapping(PaymentWebhookController.PATH)
internal class PaymentWebhookController(
    private val webhooks: PaymentWebhooks,
) {
    @PostMapping("/{reference:[A-Za-z0-9_-]{43}}")
    @SignedWebhook("The account's adapter checks the gateway's signature before reading the body")
    fun receive(
        @PathVariable reference: String,
        @RequestHeader headers: HttpHeaders,
        @RequestBody(required = false) body: ByteArray?,
    ): ResponseEntity<Unit> {
        val (_, account) = TenantReference.parse(reference) ?: return ResponseEntity.notFound().build()
        val bytes = body ?: ByteArray(0)
        if (bytes.size > MAX_BODY) return ResponseEntity.status(PAYLOAD_TOO_LARGE).build()
        webhooks.receive(account, bytes) { headers.getFirst(it) }
        return ResponseEntity.noContent().build()
    }

    companion object {
        const val PATH = "/webhooks/payments"
        private const val MAX_BODY = 64 * 1024
        private const val PAYLOAD_TOO_LARGE = 413

        fun pathFor(reference: String): String = "$PATH/$reference"
    }
}
