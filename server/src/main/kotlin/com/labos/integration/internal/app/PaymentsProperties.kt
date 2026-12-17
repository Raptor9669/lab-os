package com.labos.integration.internal.app

import com.labos.integration.internal.domain.PaymentProvider
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * Which payment gateways labs may connect here, and how long a UPI QR stays payable (ADR-062).
 * No provider by default: each environment names those it enables, so a server never offers the
 * simulator by mistake.
 */
@ConfigurationProperties("labos.integration.payments")
internal data class PaymentsProperties(
    val providers: Set<PaymentProvider> = emptySet(),
    /** How long a UPI QR stays payable, such as 15m. */
    val requestLifetime: Duration,
) {
    init {
        require(!requestLifetime.isNegative && !requestLifetime.isZero) { "labos.integration.payments.request-lifetime is positive" }
    }
}
