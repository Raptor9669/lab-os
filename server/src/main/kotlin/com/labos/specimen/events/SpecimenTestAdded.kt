package com.labos.specimen.events

import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.SiteId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import com.labos.specimen.SpecimenId
import java.time.Instant
import java.util.UUID

/**
 * An accepted sample took a test added to its visit (ADR-112). It says all a listener needs of the
 * sample, with every test it now carries, so it may be heard before the sample's acceptance is.
 */
data class SpecimenTestAdded(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val specimenId: SpecimenId,
    val siteId: SiteId,
    val visitId: VisitId,
    val sampleId: String,
    val acceptedAt: Instant,
    /** Every test the sample carries now, [added] among them. */
    val items: List<SpecimenAccepted.Item>,
    val added: OrderItemId,
) : TenantEvent
