package com.labos.specimen.events

import com.labos.orders.VisitId
import com.labos.platform.SiteId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import com.labos.specimen.SpecimenId
import java.time.Instant
import java.util.UUID

/** The lab received a sample (ADR-041): the transport turnaround ends and the lab's starts. */
data class SpecimenReceived(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val specimenId: SpecimenId,
    val siteId: SiteId,
    val visitId: VisitId,
) : TenantEvent
