package com.labos.specimen.internal.app

import com.labos.catalog.Tests
import com.labos.orders.VisitSummary
import com.labos.specimen.internal.domain.OrderOfDraw
import org.springframework.stereotype.Component

/** The tubes a visit's tests need, by each test's tube and when its sample is taken, in the order of draw. */
@Component
internal class PlanTubes(
    private val tests: Tests,
) {
    fun of(visit: VisitSummary): List<OrderOfDraw.PlannedTube> {
        val versions = visit.items.map { it.testVersionId }
        val tubes = tests.tubes(versions)
        val timings = tests.timings(versions)
        return OrderOfDraw.plan(
            visit.items.map { OrderOfDraw.ToCollect(it.id, tubes.getValue(it.testVersionId), timings[it.testVersionId]) },
        )
    }
}
