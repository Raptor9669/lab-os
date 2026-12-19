package com.labos.saas.events

import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/** The lab's export [exportId] is ready to download until [expiresAt] (ADR-091). */
data class TenantExportReady(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val exportId: UUID,
    val expiresAt: Instant,
) : TenantEvent
