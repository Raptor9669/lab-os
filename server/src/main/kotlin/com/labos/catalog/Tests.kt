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

/** A version of a test as the modules that import and record its results see it: what it measures. */
data class TestVersionDetails(
    val id: TestVersionId,
    val testId: TestId,
    val testCode: String,
    val name: String,
    val parameters: List<Parameter>,
) {
    /** One analyte the version measures, by its code within the test. */
    data class Parameter(
        val code: String,
        val name: String,
    )
}

/**
 * The current lab's tests, for the modules that price, order, collect and test them. It checks no
 * permission: the use case calling it has checked its own.
 */
interface Tests {
    /** Every test with an active version, by code. */
    fun orderable(): List<OrderableTest>

    /** Of [ids], those with an active version, by ID. */
    fun orderable(ids: Collection<TestId>): Map<TestId, OrderableTest>

    /** The tube of each of [versions], which orders point at; any version, active or not. */
    fun tubes(versions: Collection<TestVersionId>): Map<TestVersionId, Tube>

    /** Each of [versions] the lab has, active or not, with what it measures. */
    fun versions(versions: Collection<TestVersionId>): Map<TestVersionId, TestVersionDetails>
}
