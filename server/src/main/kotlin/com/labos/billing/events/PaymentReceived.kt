package com.labos.billing.events

import com.labos.billing.BillId
import com.labos.billing.PaymentId
import com.labos.orders.VisitId
import com.labos.platform.Paise
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * A payment was taken against a bill (ADR-040), with what is still due after it, so a listener
 * such as the report's hold for dues knows when the bill is paid.
 */
data class PaymentReceived(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val paymentId: PaymentId,
    val billId: BillId,
    val visitId: VisitId,
    val amount: Paise,
    val due: Paise,
) : TenantEvent
