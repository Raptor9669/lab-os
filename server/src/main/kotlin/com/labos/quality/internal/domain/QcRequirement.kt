package com.labos.quality.internal.domain

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerCode
import com.labos.instruments.MeasuredParameter
import com.labos.platform.FieldError
import java.time.Duration
import java.time.Instant

/** What the lab does with results measured without a QC run that passed (ADR-145). */
enum class WhenQcMissing(
    val code: String,
) {
    IGNORE("ignore"),
    WARN("warn"),
    HOLD("hold"),
    ;

    companion object {
        fun fromCode(code: String): WhenQcMissing = entries.first { it.code == code }
    }
}

/** How recent a passing QC run must be, and what happens without one (REQ-QUAL-017). */
data class QcRequirement(
    val whenMissing: WhenQcMissing,
    val withinHours: Int,
) {
    /** The earliest a run may have been made to count for a result measured [at]. */
    fun since(at: Instant): Instant = at.minus(Duration.ofHours(withinHours.toLong()))

    companion object {
        private val HOURS = 1..168

        /** What a lab that chose nothing gets: a warning, over a day. */
        val DEFAULT = QcRequirement(WhenQcMissing.WARN, 24)

        fun of(
            whenMissing: WhenQcMissing,
            withinHours: Int,
        ): QcRequirement {
            if (withinHours !in HOURS) throw InvalidQcRequirement(listOf(FieldError("withinHours", "Range")))
            return QcRequirement(whenMissing, withinHours)
        }
    }
}

/**
 * The tests of an analyzer that share a code (ADR-144): the analyzer does one and the same
 * measurement for them, so QC of one says as much of the others.
 */
class SharedCodes(
    private val codes: Map<String, List<AnalyzerCode>>,
) {
    /** [test], and every test that shares a code with it. */
    fun testsWith(test: TestId): Set<TestId> =
        codes.values
            .map { mapped -> mapped.map { it.parameter.testId } }
            .filter { test in it }
            .flatten()
            .toSet() + test

    /** The [parameters] of [test], and those of other tests measured by the same codes, by test. */
    fun parametersWith(
        test: TestId,
        parameters: Set<String>,
    ): Map<TestId, Set<String>> {
        val own = parameters.map { MeasuredParameter(test, it) }.toSet()
        val shared = codes.values.map { mapped -> mapped.map { it.parameter } }.filter { mapped -> mapped.any { it in own } }.flatten()
        return (own + shared).groupBy({ it.testId }, { it.parameterCode }).mapValues { it.value.toSet() }
    }
}
