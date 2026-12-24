package com.labos.specimen.internal.app

import com.labos.catalog.TestVersionId
import com.labos.catalog.Tests
import com.labos.orders.OrderItemId
import com.labos.orders.VisitSummary
import com.labos.specimen.internal.domain.Specimen
import com.labos.specimen.internal.domain.StabilityBreach
import com.labos.specimen.internal.domain.StabilityRules
import org.springframework.stereotype.Component

/**
 * Which of a received sample's tests it was past the stability limits of when it came (REQ-SPEC-018).
 * Worked out from the recorded times and the test versions ordered, neither of which ever changes.
 */
@Component
internal class SampleStabilityChecks(
    private val tests: Tests,
) {
    /** The breaches of each of [specimens], by its tests; [visits] holds every one's visit. */
    fun breaches(
        specimens: List<Specimen>,
        visits: Collection<VisitSummary>,
    ): Map<Specimen, Map<OrderItemId, StabilityBreach>> {
        val versions: Map<OrderItemId, TestVersionId> = visits.flatMap { it.items }.associate { it.id to it.testVersionId }
        val received = specimens.filter { it.received != null }
        val limits = tests.stability(received.flatMap { it.items }.mapNotNull(versions::get).toSet())
        return received.associateWith { specimen ->
            specimen.items
                .mapNotNull { item ->
                    val limit = versions[item]?.let(limits::get) ?: return@mapNotNull null
                    StabilityRules
                        .breach(
                            limit,
                            checkNotNull(specimen.collected).at,
                            checkNotNull(specimen.received).at,
                            specimen.sending?.temperature,
                        )?.let { item to it }
                }.toMap()
        }
    }
}
