package com.labos.orders

import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId

/** A test added to a visit after it was made: its item, and the active version it was ordered at. */
data class AddedTest(
    val item: OrderItemId,
    val version: TestVersionId,
)

/**
 * Adds tests to the current lab's visits after they are made, as an approved reflex test is
 * (ADR-112). The module that decides on the test calls it inside its own transaction. It checks no
 * permission of its own: the use case calling it has checked its own.
 */
interface AddedTests {
    /** Whether [visit] was ever ordered [test], even if the test was cancelled since: it is ordered once (ADR-100). */
    fun ordered(
        visit: VisitId,
        test: TestId,
    ): Boolean

    /**
     * Adds [test] to [visit] at its active version, at its price now on the visit's rate card.
     * Refused with ORDERS_TEST_ALREADY_ORDERED, ORDERS_VISIT_FULL, ORDERS_REPORT_SIGNED when every
     * test of the visit is on a signed report, ORDERS_TEST_NOT_ORDERABLE without an active version,
     * and ORDERS_TEST_NOT_PRICED without a price.
     */
    fun add(
        visit: VisitId,
        test: TestId,
    ): AddedTest
}
