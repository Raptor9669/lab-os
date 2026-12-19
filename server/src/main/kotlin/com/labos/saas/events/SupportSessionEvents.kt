package com.labos.saas.events

import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/** The lab admin approved a support session: operator [operatorId] may see the lab in [scope] until [endsAt] (ADR-089). */
data class SupportSessionStarted(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val sessionId: UUID,
    val operatorId: UUID,
    val scope: String,
    val endsAt: Instant,
) : TenantEvent

/** A support session ended: at its end time, or sooner when the lab admin or the operator ended it (ADR-089). */
data class SupportSessionEnded(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val sessionId: UUID,
    val operatorId: UUID,
    /** `user`, `operator` or `system`. */
    val endedBy: String,
) : TenantEvent
