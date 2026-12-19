package com.labos.quality.internal.domain

import com.labos.platform.UserId
import com.labos.quality.ComparableTest
import com.labos.quality.ComparableValue
import java.math.BigDecimal
import java.time.Instant
import java.util.Locale
import java.util.UUID

/** What a difference between the old LIS and Lab OS is (ADR-094). */
enum class DifferenceKind(
    val code: String,
) {
    /** The old LIS gives a sample, test or parameter Lab OS doesn't have. */
    NOT_IN_LAB_OS("not-in-lab-os"),

    /** Lab OS has a value of a sample in the export that the export doesn't give. */
    NOT_IN_EARLIER_SYSTEM("not-in-earlier-system"),

    /** Lab OS hasn't validated the test, so nothing of it is compared. */
    NOT_VALIDATED("not-validated"),
    VALUE("value"),
    UNIT("unit"),
    FLAG("flag"),
    RANGE("range"),
    ;

    companion object {
        fun fromCode(code: String): DifferenceKind = entries.first { it.code == code }
    }
}

/** A row of the old LIS's export: a parameter's value of a test on a sample, by Lab OS's codes. */
data class EarlierValue(
    val sampleId: String,
    /** In capitals, as compared. */
    val testCode: String,
    /** In capitals, as compared. */
    val parameterCode: String,
    val value: String,
    val unit: String?,
    /** A flag's code, such as `low`. */
    val flag: String?,
    val rangeLow: BigDecimal?,
    val rangeHigh: BigDecimal?,
) {
    override fun toString(): String = "EarlierValue($sampleId, $testCode, $parameterCode)"
}

/** A difference a comparison found, before it is kept. A sensitive test's texts are null (ADR-079). */
data class FoundDifference(
    val sampleId: String,
    val testCode: String,
    /** Null only for a test not validated, which is compared as a whole. */
    val parameterCode: String?,
    val kind: DifferenceKind,
    val earlier: String?,
    val labOs: String?,
) {
    override fun toString(): String = "FoundDifference($sampleId, $testCode, $parameterCode, $kind)"
}

/** What comparing an export with Lab OS found: how many values matched, and every difference. */
data class Comparison(
    val samples: Int,
    val matched: Int,
    val differences: List<FoundDifference>,
)

/** A comparison as kept, with how many of its differences are still unexplained. */
data class ParallelRun(
    val id: UUID,
    val rows: Int,
    val samples: Int,
    val matched: Int,
    val differences: Int,
    val unexplained: Int,
    val createdAt: Instant,
    val createdBy: UserId,
)

/** A difference as kept, with its explanation once given. */
data class ParallelRunDifference(
    val id: UUID,
    val runId: UUID,
    val found: FoundDifference,
    val explanation: Explanation?,
) {
    data class Explanation(
        val text: String,
        val at: Instant,
        val by: UserId,
    )
}

/** How the parallel run compares the old LIS's values with Lab OS's (ADR-094). Deterministic, and nothing else. */
object ParallelRunRules {
    const val MAX_EXPLANATION = 500

    /** The longest text a difference keeps of either system's value. */
    const val MAX_TEXT = 200

    /** [earlier], the export's rows, against [labOs], the tests Lab OS has on the samples the rows name. */
    fun compare(
        earlier: List<EarlierValue>,
        labOs: List<ComparableTest>,
    ): Comparison {
        val tests = labOs.associateBy { it.sampleId to it.testCode.uppercase(Locale.ROOT) }
        val given = earlier.mapTo(HashSet()) { Triple(it.sampleId, it.testCode, it.parameterCode) }
        val differences = mutableListOf<FoundDifference>()
        var matched = 0
        for (row in earlier) {
            val found = compare(row, tests[row.sampleId to row.testCode]) ?: continue
            if (found.isEmpty()) matched++ else differences += found
        }
        val samples = earlier.mapTo(HashSet()) { it.sampleId }
        for (test in labOs.filter { it.sampleId in samples }.sortedWith(compareBy({ it.sampleId }, { it.testCode }))) {
            val code = test.testCode.uppercase(Locale.ROOT)
            if (!test.validated) {
                differences += FoundDifference(test.sampleId, code, null, DifferenceKind.NOT_VALIDATED, null, null)
                continue
            }
            test.values
                .filter { Triple(test.sampleId, code, it.parameterCode.uppercase(Locale.ROOT)) !in given }
                .forEach { value ->
                    differences +=
                        FoundDifference(
                            test.sampleId,
                            code,
                            value.parameterCode.uppercase(Locale.ROOT),
                            DifferenceKind.NOT_IN_EARLIER_SYSTEM,
                            null,
                            value.reported.takeUnless { test.sensitive },
                        )
                }
        }
        return Comparison(samples.size, matched, differences)
    }

    /**
     * Each way [row] differs from Lab OS's [test], empty when it matches; null when the test isn't
     * validated, which is listed once on its own and nothing of it compared.
     */
    private fun compare(
        row: EarlierValue,
        test: ComparableTest?,
    ): List<FoundDifference>? {
        if (test != null && !test.validated) return null
        val value = test?.values?.firstOrNull { it.parameterCode.uppercase(Locale.ROOT) == row.parameterCode }
        return if (test == null || value == null) {
            listOf(difference(row, test, DifferenceKind.NOT_IN_LAB_OS, row.value, null))
        } else {
            compare(row, test, value)
        }
    }

    /** Each way [row] differs from Lab OS's [value] of [test]: at most one of each kind. */
    private fun compare(
        row: EarlierValue,
        test: ComparableTest,
        value: ComparableValue,
    ): List<FoundDifference> =
        buildList {
            if (!sameValue(row.value, value.reported)) add(difference(row, test, DifferenceKind.VALUE, row.value, value.reported))
            if (row.unit != null && row.unit != value.unit) add(difference(row, test, DifferenceKind.UNIT, row.unit, value.unit))
            if (row.flag != null && row.flag != value.flag) add(difference(row, test, DifferenceKind.FLAG, row.flag, value.flag))
            if ((row.rangeLow != null || row.rangeHigh != null) && !sameRange(row, value)) {
                add(difference(row, test, DifferenceKind.RANGE, range(row.rangeLow, row.rangeHigh), range(value.rangeLow, value.rangeHigh)))
            }
        }

    /** Numbers when both are numbers, so `11.20` is `11.2`; otherwise text, ignoring case and spaces at the ends. */
    fun sameValue(
        earlier: String,
        labOs: String,
    ): Boolean {
        val a = earlier.trim().toBigDecimalOrNull()
        val b = labOs.trim().toBigDecimalOrNull()
        return if (a != null && b != null) a.compareTo(b) == 0 else earlier.trim().equals(labOs.trim(), ignoreCase = true)
    }

    private fun sameRange(
        row: EarlierValue,
        value: ComparableValue,
    ): Boolean = sameLimit(row.rangeLow, value.rangeLow) && sameLimit(row.rangeHigh, value.rangeHigh)

    private fun sameLimit(
        a: BigDecimal?,
        b: BigDecimal?,
    ): Boolean = if (a == null || b == null) a == b else a.compareTo(b) == 0

    private fun range(
        low: BigDecimal?,
        high: BigDecimal?,
    ): String = "${low?.toPlainString().orEmpty()}–${high?.toPlainString().orEmpty()}"

    private fun difference(
        row: EarlierValue,
        test: ComparableTest?,
        kind: DifferenceKind,
        earlier: String?,
        labOs: String?,
    ): FoundDifference {
        val hidden = test?.sensitive == true
        return FoundDifference(
            sampleId = row.sampleId,
            testCode = row.testCode,
            parameterCode = row.parameterCode,
            kind = kind,
            earlier = earlier?.take(MAX_TEXT)?.takeUnless { hidden },
            labOs = labOs?.take(MAX_TEXT)?.takeUnless { hidden },
        )
    }
}
