package com.labos.results.internal.domain

import com.labos.catalog.TestId
import com.labos.catalog.TestVersionDetails
import com.labos.catalog.TestVersionId
import com.labos.identity.PatientId
import com.labos.identity.Sex
import com.labos.instruments.AnalyzerId
import com.labos.instruments.InstrumentResultId
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.SiteId
import com.labos.platform.UserId
import com.labos.results.TestResultId
import com.labos.specimen.SpecimenId
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/**
 * A validated test reopened, before its report is signed (ADR-101) or for its amendment (ADR-073):
 * why, who asked and when, and who had validated it.
 */
data class TestReopening(
    val reason: String,
    val reopenedBy: UserId,
    val reopenedAt: Instant,
    val validatedBy: UserId,
    val validatedAt: Instant,
) {
    init {
        require(reason.isNotBlank() && reason.length <= MAX_REASON) { "A reopening has a reason" }
    }

    override fun toString(): String = "TestReopening($reopenedAt)"

    companion object {
        const val MAX_REASON = 500
    }
}

/** Where a test's result is: waiting for values, waiting for validation, validated, or cancelled (ADR-044, ADR-100). */
enum class TestResultStatus(
    val code: String,
) {
    IN_PROCESS("in-process"),
    TO_VALIDATE("to-validate"),
    VALIDATED("validated"),

    /** Its test was cancelled at the visit (ADR-100): it keeps what it had and never changes again. */
    CANCELLED("cancelled"),

    /**
     * Its sample was rejected after acceptance (ADR-102): it keeps what it had, and the recollected
     * sample gets a new test result for the test.
     */
    SAMPLE_REJECTED("sample-rejected"),
    ;

    /** Whether the work was dropped unfinished, so no report counts or prints it: cancelled, or its sample rejected. */
    val dropped: Boolean get() = this == CANCELLED || this == SAMPLE_REJECTED

    /** Whether the test's work is over, so it takes no more values: validated, or dropped. */
    val closed: Boolean get() = this == VALIDATED || dropped

    companion object {
        fun fromCode(code: String): TestResultStatus = entries.first { it.code == code }
    }
}

/** How a value with a unit compares with the range used (REQ-RSLT-003, REQ-RSLT-004). */
enum class Flag(
    val code: String,
) {
    NORMAL("normal"),
    LOW("low"),
    HIGH("high"),

    /** Below the range's critical low: it opens a critical alert (ADR-068). */
    CRITICAL_LOW("critical-low"),

    /** Above the range's critical high: it opens a critical alert (ADR-068). */
    CRITICAL_HIGH("critical-high"),

    /** No one range of the version applies to the patient, and the value is beyond no critical limit that might (ADR-104). */
    NO_RANGE("no-range"),

    /** The value isn't a plain number, such as `***`, or is one behind a limit sign that settles nothing, such as `>5` (ADR-104). */
    NOT_NUMERIC("not-numeric"),

    /** The analyzer sent it in a unit that isn't the parameter's, so it isn't compared. */
    UNIT_MISMATCH("unit-mismatch"),

    /** An answer of the parameter's answer list the pathologist marked abnormal (ADR-067). */
    ABNORMAL("abnormal"),

    /** An analyzer's value that isn't one of the parameter's answers, so the test isn't validated until one is entered. */
    NOT_IN_LIST("not-in-list"),
    ;

    /** Whether the value is beyond a critical limit, so it opens a critical alert (ADR-068). */
    val critical: Boolean get() = this == CRITICAL_LOW || this == CRITICAL_HIGH

    companion object {
        fun fromCode(code: String): Flag = entries.first { it.code == code }
    }
}

/** Where a value came from. */
enum class ValueSource(
    val code: String,
) {
    ANALYZER("analyzer"),
    MANUAL("manual"),

    /** Worked out from other values of the test by its version's formula (ADR-071). */
    CALCULATED("calculated"),
    ;

    companion object {
        fun fromCode(code: String): ValueSource = entries.first { it.code == code }
    }
}

/**
 * The limits a value was flagged against; either may be open. Both are, with critical limits only,
 * for a patient no one range applies to (ADR-104).
 */
data class RangeUsed(
    val low: BigDecimal?,
    val high: BigDecimal?,
    /** The range's critical limits (ADR-068); null for none. */
    val criticalLow: BigDecimal? = null,
    val criticalHigh: BigDecimal? = null,
)

/** The analyzer result a value came from, with the unit, flags and status the analyzer sent, as their exact text. */
data class AnalyzerSource(
    val instrumentResultId: InstrumentResultId,
    val analyzerId: AnalyzerId,
    val units: String,
    val flags: String,
    /** The analyzer's status of the result; blank when it sent none. */
    val status: String = "",
) {
    /** Whether the analyzer flagged the value: anything but nothing or N, for normal. */
    val flagged: Boolean get() = flags.isNotBlank() && flags.trim() != NORMAL

    /**
     * Whether the analyzer sent the value as anything but settled (REQ-RSLT-025): a status other
     * than final or a correction of one, such as preliminary, pending or of questionable validity
     * (the result status of CLSI LIS2-A2 and of HL7 v2 table 0085). One sent with no status is
     * taken as the analyzer's result.
     */
    val unsettled: Boolean get() = status.trim().uppercase() !in SETTLED

    private companion object {
        const val NORMAL = "N"
        val SETTLED = setOf("", "F", "C")
    }
}

/** What a value says once evaluated: as reported, in which unit, its flag and the range used. */
data class Evaluation(
    val reported: String,
    val unit: String?,
    val flag: Flag?,
    val range: RangeUsed?,
)

/** How a value came about (ADR-069): entered or received, a rerun of the same sample, or a reading on a diluted one. */
enum class RevisionKind(
    val code: String,
) {
    ENTRY("entry"),
    RERUN("rerun"),
    DILUTION("dilution"),
    ;

    companion object {
        fun fromCode(code: String): RevisionKind? = entries.firstOrNull { it.code == code }
    }
}

/** One value a result had (REQ-RSLT-002). Never changed. */
data class Revision(
    val number: Int,
    /** The value as received or entered: for a dilution, the reading on the diluted sample. */
    val value: String,
    val evaluation: Evaluation,
    val source: ValueSource,
    val analyzer: AnalyzerSource?,
    /** Why it replaced the revision before; null for the first. */
    val reason: String?,
    val recordedAt: Instant,
    val recordedBy: UserId?,
    val kind: RevisionKind = RevisionKind.ENTRY,
    /** A dilution's factor: the reported value is the reading times it (ADR-069). */
    val dilutionFactor: Int? = null,
    /** The delta check made, when the parameter has a rule and the patient a last value to compare (ADR-070). */
    val delta: DeltaCheck? = null,
    /** The formula a calculated value came from, as the test result's version has it (ADR-071). */
    val formula: String? = null,
    /** Whether it is the value before it, read again against a corrected sex or age (ADR-103). */
    val reassessed: Boolean = false,
) {
    /**
     * Whether a technologist must look at it on its own (REQ-RSLT-006): anything but a normal value
     * no analyzer flagged or sent as less than final, and no delta check failed.
     */
    val needsReview: Boolean
        get() = evaluation.flag != Flag.NORMAL || analyzer?.flagged == true || analyzer?.unsettled == true || delta?.failed == true
}

/**
 * The delta check made of a value (ADR-070): the patient's last validated value it was compared
 * with, where it came from and when it was collected, the rule used, and whether the change broke it.
 */
data class DeltaCheck(
    val previousValue: BigDecimal,
    /** The test result of the last value, or the migrated result when [previousMigrated] (ADR-093). */
    val previousResultId: UUID,
    /** Whether the last value came from the lab's earlier system (ADR-093). */
    val previousMigrated: Boolean,
    val previousCollectedAt: Instant,
    val maxChange: BigDecimal?,
    val maxPercent: Int?,
    val withinDays: Int,
    val failed: Boolean,
) {
    companion object {
        /**
         * The check of [value] against [previous] by [rule]: failed when the change is above the
         * largest change, or above the percent of a last value that isn't 0.
         */
        fun of(
            value: BigDecimal,
            previous: PreviousValue,
            rule: TestVersionDetails.Delta,
        ): DeltaCheck {
            val change = value.subtract(previous.value).abs()
            val beyondChange = rule.maxChange?.let { change > it } ?: false
            val beyondPercent =
                rule.maxPercent?.let { percent ->
                    previous.value.signum() != 0 && change.multiply(HUNDRED) > previous.value.abs().multiply(BigDecimal(percent))
                } ?: false
            return DeltaCheck(
                previousValue = previous.value,
                previousResultId = previous.resultId,
                previousMigrated = previous.migrated,
                previousCollectedAt = previous.collectedAt,
                maxChange = rule.maxChange,
                maxPercent = rule.maxPercent,
                withinDays = rule.withinDays,
                failed = beyondChange || beyondPercent,
            )
        }

        private val HUNDRED = BigDecimal(100)
    }
}

/**
 * A patient's last value of a parameter, which a new one is compared with (ADR-070): a validated
 * Lab OS value, by its test result, or a migrated one from the lab's earlier system (ADR-093).
 */
data class PreviousValue(
    val value: BigDecimal,
    val resultId: UUID,
    val collectedAt: Instant,
    val migrated: Boolean = false,
)

/** A value an analyzer sent after its test was validated: kept beside the result, never applied (REQ-RSLT-019). */
data class LateValue(
    val instrumentResultId: InstrumentResultId,
    val value: String,
    val analyzerId: AnalyzerId,
    val units: String,
    val flags: String,
    val receivedAt: Instant,
)

/** A parameter of a test's result, with its revisions, oldest first, and the values that came too late to be one. */
data class ParameterResult(
    val id: UUID,
    val code: String,
    val revisions: List<Revision>,
    val lateValues: List<LateValue> = emptyList(),
) {
    val current: Revision? get() = revisions.lastOrNull()

    /**
     * Whether the value is an analyzer's that came after one a person entered (REQ-RSLT-006): the
     * analyzer may have sent the reading a correction or a dilution replaced, so it is never taken
     * unseen, however normal it looks.
     */
    val afterHandEntry: Boolean
        get() = current?.source == ValueSource.ANALYZER && revisions.any { it.source == ValueSource.MANUAL }

    /**
     * Whether analyzers sent the parameter more than one value (REQ-RSLT-025): their results are
     * heard in no promised order, so a person confirms that the one that stands is the last run.
     */
    val analyzerRepeated: Boolean
        get() = current?.source == ValueSource.ANALYZER && revisions.count { it.source == ValueSource.ANALYZER } > 1

    /** Whether a technologist must look at the value on its own; a parameter with no value yet always. */
    val needsReview: Boolean get() = current?.let { it.needsReview || afterHandEntry || analyzerRepeated } ?: true
}

/** A test an accepted sample carries, at the version ordered, and its parameters' results (ADR-044). */
data class TestResult(
    val id: TestResultId,
    val orderItemId: OrderItemId,
    val specimenId: SpecimenId,
    val visitId: VisitId,
    val siteId: SiteId,
    val sampleId: String,
    val testVersionId: TestVersionId,
    val patientSex: Sex,
    val ageDays: Int,
    val collectedAt: Instant,
    val receivedAt: Instant,
    val acceptedAt: Instant,
    val status: TestResultStatus,
    /** The patient and the test across its versions, which delta checks compare by (ADR-070); null in one made before. */
    val patientId: PatientId? = null,
    val testId: TestId? = null,
    val validatedAt: Instant?,
    val validatedBy: UserId?,
    val version: Int,
    val parameters: List<ParameterResult>,
    /** Each time it was reopened after validation, the earliest first (ADR-101). */
    val reopenings: List<TestReopening> = emptyList(),
    /** Whether it was validated against a sex or age the lab has since corrected, and not read again yet (ADR-103). */
    val patientCorrected: Boolean = false,
    /** Whether its visit is urgent: the worklist lists it first. */
    val urgent: Boolean = false,
) {
    /** Whether any value needs looking at on its own, so the test can't be validated in a batch. */
    val needsReview: Boolean get() = parameters.any { it.needsReview }

    /**
     * Refuses a test whose work is over, which takes no more values: validated (REQ-RSLT-005),
     * cancelled (ADR-100), or on a rejected sample (ADR-102).
     */
    fun checkOpen() {
        when (status) {
            TestResultStatus.VALIDATED -> throw TestValidated()
            TestResultStatus.CANCELLED -> throw TestCancelled()
            TestResultStatus.SAMPLE_REJECTED -> throw TestSampleRejected()
            TestResultStatus.IN_PROCESS, TestResultStatus.TO_VALIDATE -> Unit
        }
    }

    /** The status once every parameter has a value or not: validated or cancelled stays so. */
    fun statusWith(values: Int): TestResultStatus =
        when {
            status.closed -> status
            values == parameters.size -> TestResultStatus.TO_VALIDATE
            else -> TestResultStatus.IN_PROCESS
        }

    /**
     * Checks the test can be validated now (REQ-RSLT-005, REQ-RSLT-008): every parameter has a value,
     * none is in another unit, and none is outside its answer list.
     */
    fun checkValidatable() {
        if (parameters.any { it.current == null }) throw ValuesMissing()
        if (parameters.any { it.current?.evaluation?.flag == Flag.UNIT_MISMATCH }) throw UnitMismatch()
        if (parameters.any { it.current?.evaluation?.flag == Flag.NOT_IN_LIST }) throw NotInList()
    }

    override fun toString(): String = "TestResult($id)"
}
