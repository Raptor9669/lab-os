package com.labos.reporting.events

import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/** The lab stopped holding reports until their bills are paid (ADR-072): those it held may go. */
data class DuesHoldEnded(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
) : TenantEvent
