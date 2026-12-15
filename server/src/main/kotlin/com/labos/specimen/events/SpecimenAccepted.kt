package com.labos.specimen.events

import com.labos.catalog.TestVersionId
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.SiteId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import com.labos.specimen.SpecimenId
import java.time.Instant
import java.util.UUID

/**
 * The lab accepted a sample for testing (ADR-041), and its tests are in process: what an
 * analyzer's order cache needs to answer a host query for its [sampleId] (guide §11.4, ADR-043).
 */
data class SpecimenAccepted(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val specimenId: SpecimenId,
    val siteId: SiteId,
    val visitId: VisitId,
    val sampleId: String,
    val items: List<Item>,
) : TenantEvent {
    /** A test the sample carries: its order item, and the version of the test ordered. */
    data class Item(
        val orderItemId: OrderItemId,
        val testVersionId: TestVersionId,
    )
}
