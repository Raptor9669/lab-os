package com.labos.results.events

import com.labos.orders.VisitId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * Validated results of [visitId] were read against a reference range the lab has corrected (ADR-145):
 * they are read again once sent back to the bench, and a report signed on them may be wrong.
 */
data class ResultRangesCorrected(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val visitId: VisitId,
) : TenantEvent
