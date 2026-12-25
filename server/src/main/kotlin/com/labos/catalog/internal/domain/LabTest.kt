package com.labos.catalog.internal.domain

import com.labos.catalog.CollectionTiming
import com.labos.catalog.DisplayUnit
import com.labos.catalog.Formula
import com.labos.catalog.RangeSex
import com.labos.catalog.SampleStability
import com.labos.catalog.Trimester
import com.labos.catalog.Tube
import com.labos.platform.Department
import com.labos.platform.FieldError
import java.math.BigDecimal
import java.time.Instant
import java.util.Locale
import java.util.UUID

/**
 * A test the lab offers, by the lab's own code, which never changes (ADR-037). Its [version] is the
 * optimistic lock for the test and all its versions: every change moves it on.
 */
internal data class LabTest(
    val id: UUID,
    val code: String,
    val version: Int,
    val createdAt: Instant,
    /** When the lab stopped doing it, if it did: it can't be ordered then (ADR-148). */
    val retiredAt: Instant? = null,
) {
    companion object {
        const val MAX_CODE = 16
        private val CODE = Regex("^[A-Z0-9][A-Z0-9-]{0,15}$")

        /** [entered] as a test code: trimmed and in capitals. */
        fun code(entered: String): String {
            val code = entered.trim().uppercase(Locale.ROOT)
            if (!CODE.matches(code)) throw InvalidTest(listOf(FieldError("code", "Format")))
            return code
        }
    }
}

/** A reference range of a parameter: for a sex, an age band in days and perhaps a trimester, with its limits and their source. */
internal data class ReferenceRange(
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
    /** The trimester of pregnancy it is for; null for a range that says nothing of pregnancy (ADR-110). */
    val trimester: Trimester? = null,
) {
    /**
     * Whether one patient could fall under both ranges. A range for a trimester never meets one for
     * another or for none: a pregnant patient goes by the trimester's (ADR-110).
     */
    fun overlaps(other: ReferenceRange): Boolean =
        trimester == other.trimester && sex.meets(other.sex) && ageFromDays < (other.ageToDays ?: Int.MAX_VALUE) &&
            other.ageFromDays < (ageToDays ?: Int.MAX_VALUE)
}

/**
 * One analyte of a test: a base test, the decimals it is reported to when it has a unit, and its
 * ranges. One without a unit is entered as text, from its [answers], or as a [narrative] (ADR-067).
 */
internal data class TestParameter(
    val code: String,
    val name: String,
    val baseTest: String,
    val decimals: Int?,
    val ranges: List<ReferenceRange>,
    val answers: List<Answer> = emptyList(),
    val narrative: Boolean = false,
    /** How much a value may change from the patient's last before it is looked at (ADR-070). */
    val delta: DeltaRule? = null,
    /** How the value is worked out from other parameters of the version (ADR-071). */
    val calculation: CalculationRule? = null,
    /** The tests its value may call for (ADR-112), each once. */
    val reflexes: List<ReflexRule> = emptyList(),
    /** The unit reports print the value in, in place of the base test's (ADR-114). */
    val displayUnit: DisplayUnit? = null,
    /** What a value can't be beyond, whoever the patient is (ADR-160); null for no check. */
    val possible: PossibleValues? = null,
)

/**
 * A reflex rule: the lab's test to add when the value is abnormal, or is under [below] or over
 * [above], in the parameter's unit, and where the rule comes from.
 */
internal data class ReflexRule(
    val testId: UUID,
    val abnormal: Boolean,
    val below: BigDecimal?,
    val above: BigDecimal?,
    val source: String,
)

/**
 * The lowest and highest value a parameter can have in anyone, in its unit, either of which may be
 * open, and where they come from: a value beyond them is a mistake, not a result (ADR-160).
 */
internal data class PossibleValues(
    val low: BigDecimal?,
    val high: BigDecimal?,
    val source: String,
)

/** A calculated parameter's formula on other parameters of its version, and its source. */
internal data class CalculationRule(
    val formula: Formula,
    val source: String,
)

/** A parameter's delta rule: the largest change in its unit, as a percent of the last value, or both, within some days. */
internal data class DeltaRule(
    val maxChange: BigDecimal?,
    val maxPercent: Int?,
    val withinDays: Int,
    val source: String,
)

/** One answer of a parameter's answer list, in the order the bench reads them, and whether it is abnormal. */
internal data class Answer(
    val label: String,
    val abnormal: Boolean,
)

/** What every report of a test says under its values, such as how to read them (ADR-131), and its [source]. */
internal data class ReportComment(
    val text: String,
    val source: String,
)

/** Everything a version of a test says, checked (REQ-CATL-004, REQ-CATL-005, REQ-CATL-006). */
internal data class TestContent(
    val name: String,
    /** The department, which decides who signs its reports (ADR-047); null only in a version saved before tests named one. */
    val department: Department?,
    val method: String?,
    val tube: Tube,
    val routineHours: Int,
    val urgentHours: Int?,
    val preparation: String?,
    val parameters: List<TestParameter>,
    /**
     * A sensitive test, such as HIV, a genetic test or one PCPNDT flags: its report is never sent by
     * WhatsApp or SMS on its own (plan §3.5, ADR-050). The pathologist approves it with the version.
     */
    val sensitive: Boolean = false,
    /** How long its sample keeps before the lab receives it (ADR-111); null when the lab hasn't said. */
    val stability: SampleStability? = null,
    /** When its sample is taken, such as fasting (ADR-130); null when any time will do. */
    val timing: CollectionTiming? = null,
    /** What its reports print under its values (ADR-131); null for nothing. */
    val reportComment: ReportComment? = null,
)

/** The status of a version: open as a [DRAFT] or [REJECTED] draft, or [APPROVED], when it never changes. */
internal enum class TestVersionStatus(
    val code: String,
) {
    DRAFT("draft"),
    REJECTED("rejected"),
    APPROVED("approved"),
    ;

    companion object {
        fun fromCode(code: String): TestVersionStatus = entries.first { it.code == code }
    }
}

/** A numbered version of a test. Once approved, it never changes. */
internal data class TestVersion(
    val id: UUID,
    val testId: UUID,
    val number: Int,
    val status: TestVersionStatus,
    val content: TestContent,
    val updatedAt: Instant,
    val updatedBy: UUID?,
    val reviewedAt: Instant? = null,
    val reviewedBy: UUID? = null,
    val reviewNote: String? = null,
    /** Why it is right that somebody has no range, as the pathologist said on approving it (ADR-129). */
    val rangeGapsReason: String? = null,
) {
    val open: Boolean get() = status != TestVersionStatus.APPROVED

    /** The draft saved with [content]: a draft again, for the pathologist to review. */
    fun saved(
        content: TestContent,
        at: Instant,
        by: UUID?,
    ): TestVersion {
        check(open) { "An approved version never changes" }
        return copy(
            status = TestVersionStatus.DRAFT,
            content = content,
            updatedAt = at,
            updatedBy = by,
            reviewedAt = null,
            reviewedBy = null,
            reviewNote = null,
        )
    }

    /**
     * Approved by the pathologist [by]: active from [at], and never changed again. When its ranges
     * leave someone out, only with [rangeGapsReason] (ADR-129); a version without gaps keeps none.
     */
    fun approved(
        by: UUID,
        at: Instant,
        note: String?,
        rangeGapsReason: String?,
    ): TestVersion {
        if (status == TestVersionStatus.REJECTED) throw TestDraftRejected()
        check(status == TestVersionStatus.DRAFT) { "Only a draft is approved" }
        if (content.department == null) throw TestNeedsDepartment()
        val gaps = content.parameters.any { RangeGaps.of(it).isNotEmpty() }
        if (gaps && rangeGapsReason == null) throw TestHasRangeGaps()
        return copy(
            status = TestVersionStatus.APPROVED,
            reviewedAt = at,
            reviewedBy = by,
            reviewNote = note,
            rangeGapsReason = rangeGapsReason.takeIf { gaps },
        )
    }

    /** Rejected by the pathologist [by], for [reason]; it stays open to change. */
    fun rejected(
        by: UUID,
        at: Instant,
        reason: String,
    ): TestVersion {
        if (reason.isBlank()) throw RejectionNeedsReason()
        if (status == TestVersionStatus.REJECTED) throw TestDraftRejected()
        check(status == TestVersionStatus.DRAFT) { "Only a draft is rejected" }
        return copy(status = TestVersionStatus.REJECTED, reviewedAt = at, reviewedBy = by, reviewNote = reason)
    }
}

/** A version's number, status and, once approved, when it became active. */
internal data class TestVersionSummary(
    val number: Int,
    val status: TestVersionStatus,
    val approvedAt: Instant?,
)

/** A test as staff see it: its active version, its open draft, and every version, newest first. */
internal data class TestRecord(
    val test: LabTest,
    val active: TestVersion?,
    val draft: TestVersion?,
    val versions: List<TestVersionSummary>,
)

/** A test in the lab's list: its name, from the active version or else the draft. */
internal data class TestListing(
    val id: UUID,
    val code: String,
    val name: String,
    val activeVersion: Int?,
    val draftStatus: TestVersionStatus?,
    val retired: Boolean = false,
)
