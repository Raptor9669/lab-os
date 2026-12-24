package com.labos.results.internal.domain

import com.labos.catalog.TestId
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.SiteId
import com.labos.platform.UserId
import com.labos.results.TestResultId
import java.time.Instant
import java.util.UUID

/** A reflex test, from the value that called for it to what a signatory decided (ADR-112). */
@JvmInline
value class ReflexOrderId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

/** Where a reflex test is: waiting for a signatory, or decided. */
enum class ReflexStatus(
    val code: String,
) {
    PROPOSED("proposed"),

    /** Added to the visit and to its sample. */
    APPROVED("approved"),

    /** Not to be done, for a reason. */
    DECLINED("declined"),

    /** Its value went back to the bench, or its test was cancelled, before anyone decided. */
    WITHDRAWN("withdrawn"),
    ;

    companion object {
        fun fromCode(code: String): ReflexStatus = entries.first { it.code == code }
    }
}

/** A test a validated value called for, by a rule of its test's version. */
data class ReflexOrder(
    val id: ReflexOrderId,
    val testResultId: TestResultId,
    /** The value that called for it: its result and revision, which never changes. */
    val resultId: UUID,
    val revision: Int,
    val siteId: SiteId,
    val visitId: VisitId,
    val parameterCode: String,
    /** The test to add. */
    val testId: TestId,
    val status: ReflexStatus,
    val proposedAt: Instant,
    val decidedAt: Instant? = null,
    val decidedBy: UserId? = null,
    val note: String? = null,
    val orderItemId: OrderItemId? = null,
    val version: Int = 1,
) {
    /** Refused once someone decided, or its value went back to the bench. */
    fun requireWaiting() {
        if (status != ReflexStatus.PROPOSED) throw ReflexDecided()
    }

    /** This reflex test, approved: [item] was added to the visit. */
    fun approved(
        item: OrderItemId,
        by: UserId,
        at: Instant,
    ): ReflexOrder = decided(ReflexStatus.APPROVED, by, at).copy(orderItemId = item)

    /** This reflex test, declined for [note]. */
    fun declined(
        note: String,
        by: UserId,
        at: Instant,
    ): ReflexOrder {
        val reason = note.trim()
        when {
            reason.isEmpty() -> throw InvalidReflexDecision(listOf(FieldError("note", "Required")))
            reason.length > MAX_NOTE -> throw InvalidReflexDecision(listOf(FieldError("note", "Size")))
        }
        return decided(ReflexStatus.DECLINED, by, at).copy(note = reason)
    }

    /** This reflex test, withdrawn with its value: by whoever sent the value back, or by the system. */
    fun withdrawn(
        by: UserId?,
        at: Instant,
    ): ReflexOrder = decided(ReflexStatus.WITHDRAWN, by, at)

    private fun decided(
        status: ReflexStatus,
        by: UserId?,
        at: Instant,
    ): ReflexOrder {
        requireWaiting()
        return copy(status = status, decidedAt = at, decidedBy = by, version = version + 1)
    }

    override fun toString(): String = "ReflexOrder($id)"

    companion object {
        const val MAX_NOTE = 500
    }
}

/** The reflex test was approved, declined or withdrawn already. */
class ReflexDecided : BusinessRuleViolation("RESULTS_REFLEX_DECIDED", "The reflex test no longer waits for a decision")

/** The reflex test has no active version any more, so it can only be declined. */
class ReflexTestUnavailable : BusinessRuleViolation("RESULTS_REFLEX_TEST_UNAVAILABLE", "The reflex test has no active version")

/** Declining a reflex test: the reason is missing or too long. */
class InvalidReflexDecision(
    errors: List<FieldError>,
) : InvalidInput("RESULTS_REFLEX_DECISION_INVALID", "The decision isn't valid", errors)
