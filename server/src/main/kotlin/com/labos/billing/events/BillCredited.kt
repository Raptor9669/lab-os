package com.labos.billing.events

import com.labos.billing.BillId
import com.labos.orders.VisitId
import com.labos.platform.Paise
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/** An approved credit took [amount] off what was due on a bill, leaving [due] (ADR-139). */
data class BillCredited(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val billId: BillId,
    val visitId: VisitId,
    val amount: Paise,
    val due: Paise,
) : TenantEvent
