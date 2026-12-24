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
 * number and owes nothing, and its visit is no longer paid for: the tests not yet reported are
 * cancelled (ADR-100), and a report is held while the lab holds reports for dues (ADR-072). One
 * cancelled [toBillAgain] keeps its tests, which wait for the bill in its place (ADR-139).
 */
data class BillCancelled(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val billId: BillId,
    val visitId: VisitId,
    val refundId: RefundId,
    val toBillAgain: Boolean = false,
) : TenantEvent
