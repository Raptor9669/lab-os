package com.labos.specimen.events

import com.labos.orders.VisitId
import com.labos.platform.SiteId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import com.labos.specimen.SpecimenId
import java.time.Instant
import java.util.UUID

/**
 * The bench poured an aliquot from an accepted sample (ADR-065), and the [items] it takes moved to
 * it: the modules that test samples move them to the aliquot's [sampleId]. The aliquot is accepted
 * as it is poured, at [occurredAt].
 */
data class SpecimenAliquoted(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val specimenId: SpecimenId,
    val siteId: SiteId,
    val visitId: VisitId,
    val sampleId: String,
    /** The sample it was poured from, which no longer carries [items]. */
    val aliquotOf: SpecimenId,
    val items: List<SpecimenAccepted.Item>,
) : TenantEvent
