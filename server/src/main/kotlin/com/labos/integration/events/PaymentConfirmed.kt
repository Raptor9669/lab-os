package com.labos.integration.events

import com.labos.integration.PaymentRequestId
import com.labos.platform.Paise
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * The lab's gateway confirmed a UPI payment it was asked for (REQ-INTG-003, ADR-062): the money is
 * in the lab's account. Announced once per request, even when it was paid after it was cancelled.
 */
data class PaymentConfirmed(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val paymentRequestId: PaymentRequestId,
    /** The reference the caller gave the order. */
    val reference: String,
    val amount: Paise,
    /** The UPI reference (UTR) the patient's app shows, in capitals. */
    val upiReference: String,
    val paidAt: Instant,
) : TenantEvent
