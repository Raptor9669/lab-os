package com.labos.billing.events

import com.labos.billing.AdvanceId
import com.labos.billing.BillId
import com.labos.billing.RefundId
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * Money was given back for a bill or an advance (ADR-055), so the day-end close counts it as money
 * out. A refund that cancelled its bill is followed by [BillCancelled].
 */
data class RefundIssued(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val refundId: RefundId,
    val siteId: SiteId,
    /** Its bill, or null for an advance. */
    val billId: BillId?,
    /** Its advance, or null for a bill. */
    val advanceId: AdvanceId?,
    val amount: Paise,
) : TenantEvent
