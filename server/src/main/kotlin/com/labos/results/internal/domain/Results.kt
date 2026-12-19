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

/** Where a test's result is: waiting for values, waiting for validation, or validated (ADR-044). */
enum class TestResultStatus(
    val code: String,
) {
    IN_PROCESS("in-process"),
    TO_VALIDATE("to-validate"),
    VALIDATED("validated"),
    ;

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

    /** No range of the version applies to the patient. */
    NO_RANGE("no-range"),

    /** The value isn't a plain number, such as `<0.1` or `***`, so it isn't compared. */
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

/** The limits a value was flagged against; either may be open. */
data class RangeUsed(
    val low: BigDecimal?,
    val high: BigDecimal?,
    /** The range's critical limits (ADR-068); null for none. */
    val criticalLow: BigDecimal? = null,
    val criticalHigh: BigDecimal? = null,
)

/** The analyzer result a value came from, with the unit and flags the analyzer sent, as their exact text. */
data class AnalyzerSource(
    val instrumentResultId: InstrumentResultId,
    val analyzerId: AnalyzerId,
    val units: String,
    val flags: String,
) {
    /** Whether the analyzer flagged the value: anything but nothing or N, for normal. */
    val flagged: Boolean get() = flags.isNotBlank() && flags.trim() != NORMAL

    private companion object {
        const val NORMAL = "N"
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
) {
    /**
     * Whether a technologist must look at it on its own (REQ-RSLT-006): anything but a normal value
     * no analyzer flagged and no delta check failed.
     */
    val needsReview: Boolean get() = evaluation.flag != Flag.NORMAL || analyzer?.flagged == true || delta?.failed == true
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

/** A parameter of a test's result, with its revisions, oldest first. */
data class ParameterResult(
    val id: UUID,
    val code: String,
    val revisions: List<Revision>,
) {
    val current: Revision? get() = revisions.lastOrNull()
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
) {
    /** Whether any value needs looking at on its own, so the test can't be validated in a batch. */
    val needsReview: Boolean get() = parameters.any { it.current?.needsReview ?: true }

    /** The status once every parameter has a value or not: validated stays so. */
    fun statusWith(values: Int): TestResultStatus =
        when {
            status == TestResultStatus.VALIDATED -> status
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
