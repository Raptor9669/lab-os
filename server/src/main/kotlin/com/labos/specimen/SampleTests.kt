package com.labos.specimen

import com.labos.catalog.TestVersionId
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId

/**
 * Puts tests added to a visit on a sample the lab already has (ADR-112). The module that decides on
 * the test calls it inside its own transaction. It checks no permission of its own: the use case
 * calling it has checked its own.
 */
interface SampleTests {
    /**
     * A sample of [visit] that can still take a test at [version], held until the transaction ends:
     * accepted, in the test's tube, and within its stability limits now; [preferred] if it will do.
     * Refused with SPECIMEN_NO_STABILITY_LIMITS when the version has none, SPECIMEN_NO_SAMPLE_FOR_TEST
     * when the lab has no such sample, and SPECIMEN_PAST_STABILITY when each one it has is too old.
     */
    fun hold(
        visit: VisitId,
        version: TestVersionId,
        preferred: SpecimenId,
    ): SpecimenId

    /** Puts [item] on [specimen], held by [hold], and moves the item to in process. */
    fun add(
        specimen: SpecimenId,
        item: OrderItemId,
    )
}
