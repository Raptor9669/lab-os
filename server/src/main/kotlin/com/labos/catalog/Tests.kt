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
 * The current lab's tests, for the modules that price, order and collect them. It checks no
 * permission: the use case calling it has checked its own.
 */
interface Tests {
    /** Every test with an active version, by code. */
    fun orderable(): List<OrderableTest>

    /** Of [ids], those with an active version, by ID. */
    fun orderable(ids: Collection<TestId>): Map<TestId, OrderableTest>

    /** The tube of each of [versions], which orders point at; any version, active or not. */
    fun tubes(versions: Collection<TestVersionId>): Map<TestVersionId, Tube>
}
