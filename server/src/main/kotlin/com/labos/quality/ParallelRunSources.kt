package com.labos.quality

import java.math.BigDecimal

/**
 * A test on a sample as Lab OS has it now, for the parallel-run comparison (ADR-094): its current
 * values, reported to their decimals, with their units, flags and the range used.
 */
data class ComparableTest(
    val sampleId: String,
    val testCode: String,
    /** A sensitive test, whose values the comparison never copies (ADR-079). */
    val sensitive: Boolean,
    val validated: Boolean,
    /** Each parameter's current value; one with no value yet is left out. */
    val values: List<ComparableValue>,
) {
    override fun toString(): String = "ComparableTest($sampleId, $testCode)"
}

/** A parameter's current value as reported. */
data class ComparableValue(
    val parameterCode: String,
    val reported: String,
    /** The UCUM unit; null for a value reported as text. */
    val unit: String?,
    /** Its flag's code, such as `low` or `critical-high`; null for a value reported as text. */
    val flag: String?,
    val rangeLow: BigDecimal?,
    val rangeHigh: BigDecimal?,
) {
    override fun toString(): String = "ComparableValue($parameterCode)"
}

/**
 * The tests on samples, as the parallel-run comparison reads them (ADR-094), which `results`
 * provides. It checks no permission: the use case calling it has checked its own.
 */
interface ComparableResults {
    /** The tests on each of [sampleIds] the lab has; a sample with none is left out. */
    fun ofSamples(sampleIds: Collection<String>): List<ComparableTest>
}
