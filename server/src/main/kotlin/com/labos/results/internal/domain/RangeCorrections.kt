package com.labos.results.internal.domain

import com.labos.catalog.TestId
import com.labos.catalog.TestVersionDetails
import com.labos.catalog.TestVersionId
import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.StateConflict
import com.labos.platform.UserId
import java.time.Instant
import java.util.UUID

/**
 * A signatory's approval that chosen results of [testId] are read against the ranges of [versionId],
 * which corrects a range approved before (ADR-145).
 */
data class RangeCorrection(
    val id: UUID,
    val testId: TestId,
    val versionId: TestVersionId,
    val reason: String,
    val approvedAt: Instant,
    val approvedBy: UserId,
) {
    override fun toString(): String = "RangeCorrection($id)"
}

/** How a parameter's value, if it has one, reads against the ranges in use, and against the corrected ones. */
data class RangeChange(
    val parameterCode: String,
    val parameterName: String,
    val decimals: Int?,
    val before: Evaluation?,
    val after: Evaluation?,
    val rangeBefore: RangeUsed?,
    val rangeAfter: RangeUsed?,
) {
    override fun toString(): String = "RangeChange($parameterCode)"
}

/** What a corrected reference range changes of the results already measured (REQ-RSLT-034, REQ-RSLT-035). */
object RangeCorrections {
    /** The most tests one approval may name. */
    const val MAX_TESTS = 200
    private const val MAX_REASON = 500

    /**
     * Whether the ranges of [corrected] hold for what [measured] measured: the same method, and each of
     * its parameters in the same unit and decimals, with the same answers and formula. A version that
     * changed any of these measures something else, and its ranges say nothing of earlier values.
     */
    fun holdFor(
        measured: TestVersionDetails,
        corrected: TestVersionDetails,
    ): Boolean {
        val others = corrected.parameters.associateBy { it.code }
        return measured.testId == corrected.testId && measured.method == corrected.method &&
            measured.parameters.all { one -> others[one.code]?.let { sameMeasurement(one, it) } == true }
    }

    private fun sameMeasurement(
        one: TestVersionDetails.Parameter,
        other: TestVersionDetails.Parameter,
    ): Boolean =
        one.unit == other.unit && one.decimals == other.decimals && one.answers == other.answers &&
            one.calculation?.formula?.text == other.calculation?.formula?.text

    /** [measured] with each parameter's ranges, and the possible values around them (ADR-160), as [corrected] has them. */
    fun withRangesOf(
        measured: TestVersionDetails,
        corrected: TestVersionDetails,
    ): TestVersionDetails {
        val limits = corrected.parameters.associateBy { it.code }
        return measured.copy(
            parameters =
                measured.parameters.map { one ->
                    limits[one.code]?.let { one.copy(ranges = it.ranges, possible = it.possible) } ?: one
                },
        )
    }

    /**
     * What reading [test] with [corrected] in place of [inUse] changes: each value that reads
     * differently, and each parameter still without one whose value would be held to another range.
     */
    fun changes(
        test: TestResult,
        inUse: TestVersionDetails,
        corrected: TestVersionDetails,
    ): List<RangeChange> {
        val after = corrected.parameters.associateBy { it.code }
        val names = inUse.parameters.associateBy { it.code }
        return test.parameters.mapNotNull { parameter ->
            val old = names[parameter.code] ?: return@mapNotNull null
            val new = after[parameter.code] ?: return@mapNotNull null
            val current = parameter.current
            // One that couldn't be measured says the same against any range.
            if (current?.notMeasurable != null || old.unit == null) return@mapNotNull null
            val rangeBefore = ResultRules.rangeUsed(old, test.patient)
            val rangeAfter = ResultRules.rangeUsed(new, test.patient)
            val read = current?.readAgainst(new, test.patient)
            val differs = if (current == null) rangeBefore != rangeAfter else read != current.evaluation
            RangeChange(parameter.code, old.name, old.decimals, current?.evaluation, read, rangeBefore, rangeAfter).takeIf { differs }
        }
    }

    /** [raw] trimmed: 1 to 500 characters. */
    fun reason(raw: String): String {
        val reason = raw.trim()
        if (reason.isEmpty()) throw InvalidRangeCorrection(listOf(FieldError("reason", "Required")))
        if (reason.length > MAX_REASON) throw InvalidRangeCorrection(listOf(FieldError("reason", "Size")))
        return reason
    }
}

/** The tests or the reason of a correction aren't valid. */
class InvalidRangeCorrection(
    errors: List<FieldError>,
) : InvalidInput("RESULTS_RANGE_CORRECTION_INVALID", "The tests or the reason aren't valid", errors)

/** The version named is no longer the test's active one: its ranges were corrected again. */
class RangesChangedAgain :
    StateConflict("RESULTS_RANGES_CHANGED_AGAIN", "The test has another active version now: check what it changes first")

/** The test has no active version, so there are no ranges to read its results against. */
class NoRangesInForce : BusinessRuleViolation("RESULTS_NO_RANGES_IN_FORCE", "The test has no active version")
