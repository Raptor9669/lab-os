package com.labos.orders.internal.domain

import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.UserId
import java.time.Instant

/** A test of a visit that won't be done (ADR-100): why, by whom, when, and the status it had. */
internal data class ItemCancellation(
    val orderItemId: OrderItemId,
    val visitId: VisitId,
    val previousStatus: OrderItemStatus,
    val reason: String,
    val cancelledBy: UserId,
    val cancelledAt: Instant,
    /** Whether an amendment took it off the signed report that carried it (ADR-141). */
    val withdrawn: Boolean = false,
) {
    init {
        require(previousStatus in move.from) { "Only a test no signed report carries is cancelled, or one its amendment withdraws" }
        require(reason.isNotBlank() && reason.length <= MAX_REASON) { "A cancellation has a reason" }
    }

    val move: OrderItemMove get() = if (withdrawn) OrderItemMove.WITHDRAW else OrderItemMove.CANCEL

    override fun toString(): String = "ItemCancellation($orderItemId)"

    companion object {
        const val MAX_REASON = 500
    }
}

/** A cancellation that can't be made as asked, each reason at the field it concerns. */
internal class InvalidCancellation(
    errors: List<FieldError>,
) : InvalidInput("ORDERS_CANCELLATION_INVALID", "The tests can't be cancelled as asked", errors)

/** A test a signed report carries, or one cancelled already, can't be cancelled (ADR-100). */
internal class TestNotCancellable :
    BusinessRuleViolation(
        "ORDERS_TEST_NOT_CANCELLABLE",
        "A test that is cancelled already or on a signed report can't be cancelled: a signed report is amended",
    )

/** A test sent out, validated or on a signed report doesn't go back to wait for another sample (ADR-102). */
internal class TestsPastBench :
    BusinessRuleViolation(
        "ORDERS_TESTS_PAST_BENCH",
        "A test of the sample is sent out, validated or on a signed report, so the sample can't be rejected",
    )
