package com.labos.catalog

/** A test the lab can order: one with an active version, which an order points at (ADR-037). */
data class OrderableTest(
    val id: TestId,
    val code: String,
    /** The active version's name. */
    val name: String,
    val versionId: TestVersionId,
    val versionNumber: Int,
)

/**
 * The current lab's tests that can be ordered, for the modules that price and order them. It
 * checks no permission: the use case calling it has checked its own.
 */
interface Tests {
    /** Every test with an active version, by code. */
    fun orderable(): List<OrderableTest>

    /** Of [ids], those with an active version, by ID. */
    fun orderable(ids: Collection<TestId>): Map<TestId, OrderableTest>
}
