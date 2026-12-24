package com.labos.specimen.events

import com.labos.orders.VisitId
import com.labos.platform.SiteId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import com.labos.specimen.SpecimenId
import java.time.Instant
import java.util.UUID

/** A collected sample was sent to the lab, and is in transit until it is received (ADR-111). */
data class SpecimenSent(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val specimenId: SpecimenId,
    val siteId: SiteId,
    val visitId: VisitId,
) : TenantEvent
