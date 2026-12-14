package com.labos.consent.events

import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/** Someone on staff reported an incident to the lab's breach register; [drill] when it is an exercise (ADR-034). */
data class BreachRecorded(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val breachId: UUID,
    val awareAt: Instant,
    val drill: Boolean,
) : TenantEvent
