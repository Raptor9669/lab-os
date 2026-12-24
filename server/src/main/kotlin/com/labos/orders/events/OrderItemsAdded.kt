package com.labos.orders.events

import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * Tests were added to a visit after it was made (ADR-112), so a listener counts them too, as
 * reporting does in how far the visit's report has come. It carries IDs only.
 */
data class OrderItemsAdded(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val visitId: VisitId,
    val items: List<OrderItemId>,
) : TenantEvent
