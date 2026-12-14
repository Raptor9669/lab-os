package com.labos.orders.events

import com.labos.catalog.TestVersionId
import com.labos.identity.PatientId
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.SiteId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * The desk made a visit with its tests (ADR-039). It carries IDs only: a listener reads what it
 * needs through the orders API, so no patient data travels in events.
 */
data class VisitCreated(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val visitId: VisitId,
    val siteId: SiteId,
    val patientId: PatientId,
    val items: List<Item>,
) : TenantEvent {
    data class Item(
        val id: OrderItemId,
        val testVersionId: TestVersionId,
    )
}
