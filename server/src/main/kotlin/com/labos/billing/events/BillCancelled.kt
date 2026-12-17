package com.labos.billing.events

import com.labos.billing.BillId
import com.labos.billing.RefundId
import com.labos.orders.VisitId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * A bill was cancelled by the refund that gave back what was paid on it (ADR-055). It keeps its
 * number and owes nothing, so a listener such as the report's hold for dues no longer waits on it.
 */
data class BillCancelled(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val billId: BillId,
    val visitId: VisitId,
    val refundId: RefundId,
) : TenantEvent
