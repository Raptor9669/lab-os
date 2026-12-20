package com.labos.orders.events

import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * Tests of a visit were cancelled (ADR-100): they won't be done, so a listener drops its work on
 * them, as results does their results and reporting its count of the visit's tests. It carries
 * IDs only; the reason stays with orders.
 */
data class OrderItemsCancelled(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val visitId: VisitId,
    val items: List<OrderItemId>,
) : TenantEvent
