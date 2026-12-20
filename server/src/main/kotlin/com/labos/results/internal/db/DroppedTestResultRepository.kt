package com.labos.results.internal.db

import com.labos.orders.OrderItemId
import com.labos.results.TestResultId
import com.labos.results.internal.db.jooq.Tables.TEST_RESULT
import com.labos.results.internal.domain.TestResultStatus
import com.labos.specimen.SpecimenId
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/**
 * Test results whose work is dropped unfinished: of a test cancelled at its visit (ADR-100), or on
 * a sample rejected after acceptance (ADR-102). Each keeps its values and never changes again.
 */
@Repository
internal class DroppedTestResultRepository(
    private val dsl: DSLContext,
) {
    /** Cancels the test results of [orderItems] that aren't dropped yet (ADR-100), and says which they were. */
    fun cancel(orderItems: Collection<OrderItemId>): List<TestResultId> =
        if (orderItems.isEmpty()) {
            emptyList()
        } else {
            dsl
                .update(TEST_RESULT)
                .set(TEST_RESULT.STATUS, TestResultStatus.CANCELLED.code)
                .set(TEST_RESULT.VERSION, TEST_RESULT.VERSION.plus(1))
                .where(TEST_RESULT.ORDER_ITEM_ID.`in`(orderItems.map { it.value }))
                .and(TEST_RESULT.STATUS.notIn(TestResultStatus.entries.filter { it.dropped }.map { it.code }))
                .returningResult(TEST_RESULT.ID)
                .fetch { TestResultId(it.value1()) }
        }

    /**
     * Sets aside the unfinished test results on [specimen], which the bench is rejecting (ADR-102),
     * and says which they were. Orders has made sure none of the sample's tests is validated.
     */
    fun setAside(specimen: SpecimenId): List<TestResultId> =
        dsl
            .update(TEST_RESULT)
            .set(TEST_RESULT.STATUS, TestResultStatus.SAMPLE_REJECTED.code)
            .set(TEST_RESULT.VERSION, TEST_RESULT.VERSION.plus(1))
            .where(TEST_RESULT.SPECIMEN_ID.eq(specimen.value))
            .and(TEST_RESULT.STATUS.`in`(TestResultStatus.IN_PROCESS.code, TestResultStatus.TO_VALIDATE.code))
            .returningResult(TEST_RESULT.ID)
            .fetch { TestResultId(it.value1()) }

    /** Whether a test result on [specimen] is still open: neither validated nor dropped. */
    fun hasOpen(specimen: SpecimenId): Boolean =
        dsl.fetchExists(
            TEST_RESULT,
            TEST_RESULT.SPECIMEN_ID.eq(specimen.value),
            TEST_RESULT.STATUS.`in`(TestResultStatus.IN_PROCESS.code, TestResultStatus.TO_VALIDATE.code),
        )

    /** Whether [orderItem]'s test result on [specimen] was set aside when the sample was rejected (ADR-102). */
    fun wasSetAside(
        specimen: SpecimenId,
        orderItem: OrderItemId,
    ): Boolean =
        dsl.fetchExists(
            TEST_RESULT,
            TEST_RESULT.SPECIMEN_ID.eq(specimen.value),
            TEST_RESULT.ORDER_ITEM_ID.eq(orderItem.value),
            TEST_RESULT.STATUS.eq(TestResultStatus.SAMPLE_REJECTED.code),
        )
}
