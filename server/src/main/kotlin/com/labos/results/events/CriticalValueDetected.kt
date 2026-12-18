package com.labos.results.events

import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import com.labos.results.TestResultId
import java.time.Instant
import java.util.UUID

/**
 * A test's critical value opened a critical alert (ADR-068): someone must be told by [dueAt]. IDs
 * only, never the value.
 */
data class CriticalValueDetected(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val alertId: UUID,
    val testResultId: TestResultId,
    val orderItemId: OrderItemId,
    val visitId: VisitId,
    val parameterCode: String,
    val dueAt: Instant,
) : TenantEvent
