package com.labos.saas.events

import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * A lab was put on a plan, or will move to one at [effectiveFrom]: at once for an upgrade, at
 * renewal otherwise (plan §5.2). What the plan includes comes from `Entitlements`, never from
 * [plan], which no code may check.
 */
data class PlanChanged(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val plan: String,
    val version: Int,
    val effectiveFrom: Instant,
) : TenantEvent
