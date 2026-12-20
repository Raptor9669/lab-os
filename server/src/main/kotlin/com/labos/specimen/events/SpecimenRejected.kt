package com.labos.specimen.events

import com.labos.orders.VisitId
import com.labos.platform.SiteId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import com.labos.specimen.SpecimenId
import java.time.Instant
import java.util.UUID

/**
 * The bench rejected a sample, received (ADR-063) or accepted (ADR-102), for [reason], one of plan
 * §3.3's codes. Its tests are ordered, waiting for the sample recollected for it.
 */
data class SpecimenRejected(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val specimenId: SpecimenId,
    val siteId: SiteId,
    val visitId: VisitId,
    val reason: String,
) : TenantEvent
