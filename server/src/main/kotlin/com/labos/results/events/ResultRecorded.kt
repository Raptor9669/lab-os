package com.labos.results.events

import com.labos.orders.OrderItemId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import com.labos.results.TestResultId
import java.time.Instant
import java.util.UUID

/** A parameter of a test got a value, as a new revision (ADR-044). IDs only, never the value. */
data class ResultRecorded(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val testResultId: TestResultId,
    val orderItemId: OrderItemId,
    val parameterCode: String,
    val revision: Int,
) : TenantEvent
