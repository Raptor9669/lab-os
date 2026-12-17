package com.labos.test

import com.labos.integration.events.PaymentConfirmed
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionalEventListener
import java.util.concurrent.ConcurrentLinkedQueue

/** The gateway payments integration announced, as each announcing transaction commits. */
@Component
internal class TestPaymentConfirmations {
    private val heard = ConcurrentLinkedQueue<PaymentConfirmed>()

    @TransactionalEventListener
    fun on(event: PaymentConfirmed) {
        heard += event
    }

    /** [tenant]'s, in the order they were announced. */
    fun of(tenant: TestTenant): List<PaymentConfirmed> = heard.filter { it.tenantId == tenant.tenantId }
}
