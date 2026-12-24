package com.labos.quality.internal.domain

import com.labos.catalog.DisplayUnit
import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import com.labos.platform.SiteId
import com.labos.platform.UserId
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** What a LIS verification concluded (ADR-085). */
enum class VerificationOutcome(
    val code: String,
) {
    /** At least 10 test types compared, and every value matched. */
    PASSED("passed"),

    /** A value didn't match. */
    FAILED("failed"),

    /** Fewer than 10 test types could be compared. */
    TOO_FEW_TESTS("too-few-tests"),
    ;

    companion object {
        fun fromCode(code: String): VerificationOutcome = entries.first { it.code == code }
    }
}

/** What became of one value a verification compared. */
enum class ValueOutcome(
    val code: String,
) {
    MATCH("match"),
    MISMATCH("mismatch"),

    /** No signed version printed its test, or none whose render model was kept (ADR-077). */
    NOT_PRINTED("not-printed"),
    ;

    companion object {
        fun fromCode(code: String): ValueOutcome = entries.first { it.code == code }
    }
}

/** A LIS verification of a site over a period, kept as it was found, and its review. */
data class LisVerification(
    val id: UUID,
    val siteId: SiteId,
    val from: LocalDate,
    val until: LocalDate,
    val outcome: VerificationOutcome,
    val testTypes: Int,
    val compared: Int,
    val mismatched: Int,
    val notPrinted: Int,
    val createdAt: Instant,
    val createdBy: UserId,
    val review: Review?,
    val version: Int,
) {
    /** Who reviewed it, when, and their note: what was found and done, which a failed run must have. */
    data class Review(
        val at: Instant,
        val by: UserId,
        val note: String?,
    )
}

/** The analyzer's value, as its message carried it. */
data class AnalyzerReading(
    val value: String,
    val units: String,
    val receivedAt: Instant,
)

/** The value `results` stored from the analyzer's, and reported. */
data class StoredReading(
    val value: String,
    val reportedValue: String,
    val unit: String?,
)

/** What the last signed version that holds the test printed: no value when it printed the test without it. */
data class PrintedReading(
    val reportVersion: Int,
    val signedAt: Instant,
    val value: String?,
    val unit: String?,
) {
    /**
     * Whether this is [stored]'s value: as it was reported or, when the report printed a count in a unit such
     * as lakhs (ADR-114), exactly that value in that unit (ADR-147).
     */
    fun shows(stored: StoredReading): Boolean {
        val display = unit?.let(DisplayUnit::fromLabel)?.takeIf { it.covers(stored.unit, listOf(stored.reportedValue)) }
        return value == (display?.shown(stored.reportedValue) ?: stored.reportedValue)
    }
}

/** A value a verification compared, side by side as it found them. */
data class VerifiedValue(
    val testResultId: UUID,
    val testId: TestId,
    val testCode: String,
    val testName: String,
    val sampleId: String,
    val validatedAt: Instant,
    val parameterCode: String,
    val parameterName: String,
    val analyzerId: AnalyzerId,
    /** Null when instruments no longer has the result, which is itself a mismatch. */
    val analyzer: AnalyzerReading?,
    val stored: StoredReading,
    val printed: PrintedReading?,
) {
    /**
     * A value matches when the stored value is the analyzer's text, as received less the spaces
     * around it, and the printed value is the reported one, as [PrintedReading.shows] it. The comparison
     * is of text: a value printed differently from how it was stored is a mismatch for a person to look at.
     */
    val outcome: ValueOutcome
        get() =
            when {
                analyzer == null || analyzer.value.trim() != stored.value -> ValueOutcome.MISMATCH
                printed == null -> ValueOutcome.NOT_PRINTED
                !printed.shows(stored) -> ValueOutcome.MISMATCH
                else -> ValueOutcome.MATCH
            }

    override fun toString(): String = "VerifiedValue(testResultId=$testResultId, parameterCode=$parameterCode, outcome=$outcome)"
}

/** The rules of LIS verification (plan §3.7, NABL 112A, ADR-085). */
object VerificationRules {
    /** NABL 112A: at least 10 test types. */
    const val MIN_TEST_TYPES = 10

    /** NABL 112A: at least every six months. */
    const val DUE_MONTHS = 6L

    /** A period is a year at most, both days included. */
    const val MAX_DAYS = 366L

    const val MAX_NOTE = 2000

    /** The test types [values] compared: those a signed version printed. */
    fun testTypes(values: List<VerifiedValue>): Int =
        values.filter { it.outcome != ValueOutcome.NOT_PRINTED }.map { it.testId }.distinct().size

    fun outcome(values: List<VerifiedValue>): VerificationOutcome =
        when {
            values.any { it.outcome == ValueOutcome.MISMATCH } -> VerificationOutcome.FAILED
            testTypes(values) < MIN_TEST_TYPES -> VerificationOutcome.TOO_FEW_TESTS
            else -> VerificationOutcome.PASSED
        }

    /** When the next verification is due at a site whose last run reviewed as passed was made on [lastPassed]. */
    fun nextDue(lastPassed: LocalDate): LocalDate = lastPassed.plusMonths(DUE_MONTHS)
}
