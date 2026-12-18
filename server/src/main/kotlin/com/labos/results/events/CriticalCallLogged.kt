package com.labos.results.events

import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import com.labos.results.TestResultId
import java.time.Instant
import java.util.UUID

/** Staff logged a call about a critical alert (ADR-068); [reached] closes it. IDs only, never whom or what was said. */
data class CriticalCallLogged(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val alertId: UUID,
    val callId: UUID,
    val testResultId: TestResultId,
    val reached: Boolean,
) : TenantEvent
