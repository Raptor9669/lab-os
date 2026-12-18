package com.labos.specimen

import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.SiteId
import java.time.Instant

/** A sample as the modules that test it see it: where it is, whose visit, its tests, and its steps so far. */
data class SpecimenSummary(
    val id: SpecimenId,
    val siteId: SiteId,
    val visitId: VisitId,
    val sampleId: String,
    val items: List<OrderItemId>,
    /** When it was collected, or null before then. */
    val collectedAt: Instant?,
    /** When the lab received it, or null before then; an aliquot keeps its first sample's (ADR-065). */
    val receivedAt: Instant?,
    /** When the lab accepted it for testing, or null before then; an aliquot's is when it was poured. */
    val acceptedAt: Instant?,
)

/**
 * The current lab's samples, for the modules that test them. It checks no permission: the use case
 * or listener calling it has checked its own.
 */
interface Specimens {
    /** [specimen], or null when the lab has no such sample. */
    fun find(specimen: SpecimenId): SpecimenSummary?
}
