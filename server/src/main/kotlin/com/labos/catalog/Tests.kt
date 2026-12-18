package com.labos.catalog

import com.labos.platform.Department
import java.math.BigDecimal

/** A test the lab can order: one with an active version, which an order points at (ADR-037). */
data class OrderableTest(
    val id: TestId,
    val code: String,
    /** The active version's name. */
    val name: String,
    val versionId: TestVersionId,
    val versionNumber: Int,
)

/** Whom a reference range applies to. A patient whose sex is recorded as other gets [ANY] only. */
enum class RangeSex(
    val code: String,
) {
    ANY("any"),
    FEMALE("female"),
    MALE("male"),
    ;

    /** Whether one patient could fall under both: [ANY] meets either sex. */
    fun meets(other: RangeSex): Boolean = this == ANY || other == ANY || this == other

    companion object {
        fun fromCode(code: String): RangeSex? = entries.firstOrNull { it.code == code }
    }
}

/**
 * A version of a test as the modules that import and record its results see it: what it measures,
 * in which unit, to how many decimals, and against which reference ranges. A version never changes
 * once approved, so what it says can be relied on for every result recorded against it.
 */
data class TestVersionDetails(
    val id: TestVersionId,
    val testId: TestId,
    val testCode: String,
    val name: String,
    /** The department, which decides who signs its reports (ADR-047); null in a version approved before tests named one. */
    val department: Department?,
    val method: String?,
    val parameters: List<Parameter>,
    /** A sensitive test, whose report is never sent by WhatsApp or SMS on its own (plan §3.5, ADR-050). */
    val sensitive: Boolean = false,
) {
    /** One analyte the version measures, by its code within the test. */
    data class Parameter(
        val code: String,
        val name: String,
        /** The UCUM unit; null for a parameter reported as text, such as a blood group. */
        val unit: String?,
        /** The decimals a value is reported to; set exactly when there is a [unit]. */
        val decimals: Int?,
        /** The reference ranges, of which at most one applies to any patient (REQ-CATL-005). */
        val ranges: List<Range>,
        /** The answers a value must be one of, in order; empty for a parameter entered otherwise (ADR-067). */
        val answers: List<Answer> = emptyList(),
        /** Whether the value is a narrative of several lines, such as a smear's findings. */
        val narrative: Boolean = false,
        /** How much a value may change from the patient's last before it is looked at (ADR-070); null for no check. */
        val delta: Delta? = null,
        /** How the value is worked out from other parameters (ADR-071); null for one measured or entered. */
        val calculation: Calculation? = null,
    )

    /** A calculated parameter's [formula] and its [source], approved with the version (ADR-071). */
    data class Calculation(
        val formula: Formula,
        val source: String,
    )

    /**
     * A delta rule: the largest change from the patient's last value in [withinDays], in the
     * parameter's unit or as a percent of the last value, either or both, with its [source].
     */
    data class Delta(
        val maxChange: BigDecimal?,
        val maxPercent: Int?,
        val withinDays: Int,
        val source: String,
    )

    /** An answer of an answer list, and whether the pathologist marked it abnormal. */
    data class Answer(
        val label: String,
        val abnormal: Boolean,
    )

    /** A reference range: for a sex and an age band in days, with its limits, either of which may be open, and its source. */
    data class Range(
        val sex: RangeSex,
        val ageFromDays: Int,
        /** The day of age the range no longer applies from; null for no end. */
        val ageToDays: Int?,
        val low: BigDecimal?,
        val high: BigDecimal?,
        val source: String,
        /** Below it a value is critical-low, and above [criticalHigh] critical-high (ADR-068); null for none. */
        val criticalLow: BigDecimal? = null,
        val criticalHigh: BigDecimal? = null,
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
