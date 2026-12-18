package com.labos.quality

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import com.labos.instruments.InstrumentResultId
import com.labos.platform.SiteId
import java.time.Instant
import java.util.UUID

/**
 * A validated test result LIS verification may compare (ADR-085), with each of its values that came
 * from an analyzer and is still the one reported.
 */
data class VerifiableTestResult(
    /** Its ID in `results`. */
    val id: UUID,
    val visitId: UUID,
    val sampleId: String,
    val testId: TestId,
    val testCode: String,
    /** Its version's name, as a report prints it. */
    val testName: String,
    val validatedAt: Instant,
    val values: List<VerifiableValue>,
)

/** A value `results` stored from an analyzer's result, and reports. */
data class VerifiableValue(
    val parameterCode: String,
    /** The parameter's name in the test's version, as a report prints it. */
    val parameterName: String,
    val instrumentResultId: InstrumentResultId,
    val analyzerId: AnalyzerId,
    /** The value as stored from the analyzer's. */
    val value: String,
    /** The value as reported: the same, unless the test's version reports it otherwise. */
    val reportedValue: String,
    /** Its unit, as UCUM; null for a value with none. */
    val unit: String?,
) {
    override fun toString(): String = "VerifiableValue(parameterCode=$parameterCode, instrumentResultId=$instrumentResultId)"
}

/**
 * The test results LIS verification picks from (ADR-085), which `results` provides. It checks no
 * permission: the use case calling it has checked its own.
 */
interface VerifiableResults {
    /**
     * For each test with values from an analyzer validated at [siteId] from [from] until before
     * [until], up to three of its test results, spread across the period by when they were
     * validated: the first, the one in the middle and the last. Never a sensitive test, whose values
     * are for its signatories alone, and never a value no longer the analyzer's.
     */
    fun pick(
        siteId: SiteId,
        from: Instant,
        until: Instant,
    ): List<VerifiableTestResult>
}

/** A test as a report printed it: found by its visit, its sample and the name the report gave it. */
data class PrintedTestQuery(
    val visitId: UUID,
    val sampleId: String,
    val testName: String,
)

/** The last signed version of a report that printed a test, and what it printed, by parameter name. */
data class PrintedTest(
    val reportVersion: Int,
    val signedAt: Instant,
    val values: Map<String, PrintedValue>,
)

/** A value as a report printed it, with its unit as printed. */
data class PrintedValue(
    val value: String,
    val unit: String,
) {
    override fun toString(): String = "PrintedValue(***)"
}

/**
 * What signed reports printed (ADR-085), which `reporting` provides from the render model each
 * version was signed from (ADR-077). It checks no permission: the use case calling it has checked
 * its own.
 */
interface PrintedValues {
    /**
     * For each of [tests], the last signed version that printed it; absent for one no signed version
     * printed, or only a version signed before render models were kept.
     */
    fun printed(tests: Collection<PrintedTestQuery>): Map<PrintedTestQuery, PrintedTest>
}
