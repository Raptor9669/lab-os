package com.labos.billing.internal.app

import com.labos.billing.events.PaymentReceived
import com.labos.billing.internal.domain.Bill
import com.labos.billing.internal.domain.Payment
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Paise
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component

/** Audits and announces a payment recorded against a bill, however it was taken: at the desk, or through the gateway. */
@Component
internal class PaymentRecorder(
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
) {
    /** Records that [payment] was taken against [bill], leaving [due] to pay. */
    fun recorded(
        bill: Bill,
        payment: Payment,
        due: Paise,
    ) {
        auditLog.record(
            AuditEntry(
                "billing.payment.received",
                "billing.payment",
                payment.id.value,
                Purpose.BILLING,
                detail =
                    mapOf(
                        "bill" to bill.id.value,
                        "number" to bill.number,
                        "method" to payment.method,
                        "amountPaise" to payment.amount.value,
                    ) + listOfNotNull(payment.advanceId?.let { "advance" to it.value }),
            ),
        )
        events.publishEvent(
            PaymentReceived(
                eventId = Ids.new(),
                tenantId = TenantContext.current(),
                occurredAt = payment.receivedAt,
                paymentId = payment.id,
                billId = bill.id,
                visitId = bill.visitId,
                amount = payment.amount,
                due = due,
            ),
        )
    }
}
