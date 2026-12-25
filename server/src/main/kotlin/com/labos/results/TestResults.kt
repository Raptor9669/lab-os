package com.labos.results

import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId
import com.labos.identity.PatientId
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.UserId
import com.labos.specimen.SampleRemark
import java.math.BigDecimal
import java.time.Instant

/** How a value compares with the range used (ADR-044). */
enum class ValueFlag(
    val code: String,
) {
    NORMAL("normal"),
    LOW("low"),
    HIGH("high"),

    /** Beyond a critical limit of the range (ADR-068). */
    CRITICAL_LOW("critical-low"),
    CRITICAL_HIGH("critical-high"),

    /** No one range of the test's version applies to the patient, and the value is beyond no critical limit that might (ADR-104). */
    NO_RANGE("no-range"),

    /** The value isn't a number its range could be compared with: other text, or a limit that settles nothing (ADR-104). */
    NOT_NUMERIC("not-numeric"),

    /** It came in another unit, so it isn't compared; such a test is never validated. */
    UNIT_MISMATCH("unit-mismatch"),

    /** It came with no unit the lab vouched for, so it isn't compared; such a test is never validated (ADR-127). */
    UNIT_MISSING("unit-missing"),

    /** The parameter couldn't be measured on the sample: the reported words say why (ADR-144). */
    NOT_MEASURABLE("not-measurable"),

    /** An answer of the parameter's answer list marked abnormal (ADR-067). */
    ABNORMAL("abnormal"),

    /** An analyzer's value outside the answer list; such a test is never validated. */
    NOT_IN_LIST("not-in-list"),

    /** An analyzer's value beyond what the parameter can be in anyone; such a test is never validated (ADR-160). */
    IMPOSSIBLE("impossible"),
    ;

    /** Whether the report marks the value: outside its range, or an answer the pathologist marked abnormal (ADR-067). */
    val marked: Boolean get() = this == LOW || this == HIGH || critical || this == ABNORMAL

    /** Whether nothing says the value is normal: it was compared with no range (ADR-104). */
    val unchecked: Boolean get() = this == NO_RANGE || this == NOT_NUMERIC || this == NOT_MEASURABLE

    /** Whether the value is beyond a critical limit (ADR-068): it is never held back from a report. */
    val critical: Boolean get() = this == CRITICAL_LOW || this == CRITICAL_HIGH
}

/** A parameter's current value, as reported (ADR-044). */
data class ReportedValue(
    val parameterCode: String,
    /** The value as reported, to the parameter's decimals, or as entered for one reported as text. */
    val reported: String,
    /** The UCUM unit; null for a value reported as text. */
    val unit: String?,
    /** Null for a value reported as text, which is never flagged. */
    val flag: ValueFlag?,
    /** The limits of the range the value was flagged against; either may be open, and both are null when none applied. */
    val rangeLow: BigDecimal?,
    val rangeHigh: BigDecimal?,
)

/** A test's result on a visit, as reports show it: its sample's times, and its current values in report order. */
data class VisitTestResult(
    val id: TestResultId,
    val orderItemId: OrderItemId,
    val testVersionId: TestVersionId,
    val sampleId: String,
    val collectedAt: Instant,
    /** When the lab received the sample, as the report shows it. */
    val receivedAt: Instant,
    /** When the lab accepted the tube that holds the test: an aliquot's is when it was poured (ADR-065). */
    val acceptedAt: Instant,
    /** The patient's age on the day of collection, in days, which chose the ranges. */
    val ageDays: Int,
    /** When a technologist validated it, or null before then. */
    val validatedAt: Instant?,
    val validatedBy: UserId?,
    /** Each parameter's current value, in report order; a parameter with no value yet is left out. */
    val values: List<ReportedValue>,
    /**
     * Whether it was validated against a sex, age or pregnancy the lab has since corrected (ADR-103, ADR-110): its
     * flags and ranges are those of the earlier details until it is reopened and read again.
     */
    val patientCorrected: Boolean = false,
    /** Whether it was validated against reference ranges since corrected (ADR-145): they stand until it is reopened and read again. */
    val rangesCorrected: Boolean = false,
    /** What was wrong with the sample when the lab accepted it, which the report says (ADR-145). */
    val sampleRemarks: List<SampleRemark> = emptyList(),
) {
    val validated: Boolean get() = validatedAt != null

    override fun toString(): String = "VisitTestResult($id)"
}

/**
 * One of a patient's earlier results of a test, as a cumulative report shows it beside the current
 * one (ADR-075): a validated Lab OS result, or the values of one sample from the lab's earlier system (ADR-093).
 */
data class EarlierResult(
    val collectedAt: Instant,
    /** Each parameter's value as reported; a migrated result has only the parameters the earlier system gave. */
    val values: List<ReportedValue>,
    /** Whether it came from the lab's earlier system rather than Lab OS. */
    val migrated: Boolean,
)

/**
 * The current lab's test results, for the modules that report them. It checks no permission: the
 * use case or listener calling it has checked its own.
 */
interface TestResults {
    /**
     * Every test result on [visit], validated or not, in no particular order; none dropped, of a
     * test cancelled at the visit (ADR-100) or on a rejected sample (ADR-102).
     */
    fun ofVisit(visit: VisitId): List<VisitTestResult>

    /**
     * The earlier results of [test] for any of [patients] (one person's records, ADR-059) collected
     * before [before], the latest first, at most [limit]: a cumulative report's earlier results
     * (ADR-075). They are the validated Lab OS results and the migrated ones (ADR-093).
     */
    fun earlier(
        patients: Set<PatientId>,
        test: TestId,
        before: Instant,
        limit: Int,
    ): List<EarlierResult>
}
