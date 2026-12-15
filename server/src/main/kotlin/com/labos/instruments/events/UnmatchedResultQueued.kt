package com.labos.instruments.events

import com.labos.instruments.AnalyzerId
import com.labos.instruments.InstrumentResultId
import com.labos.platform.SiteId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/** An analyzer at [siteId] sent a result for a sample ID the lab doesn't know: it waits in the unmatched queue (ADR-043). */
data class UnmatchedResultQueued(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val resultId: InstrumentResultId,
    val analyzerId: AnalyzerId,
    val siteId: SiteId,
) : TenantEvent
